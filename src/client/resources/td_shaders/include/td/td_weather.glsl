/*
    Terrain Diffusion: regional weather for shader packs.

    Include once per program, after #version. Needs GLSL 1.30 or later. Declares its own uniforms
    (all named u...) and Iris' cameraPositionInt and cameraPositionFract (define
    TD_NO_CAMERA_UNIFORMS before the include if the pack declares those itself), and its functions
    are all named td_..., so it can sit next to any pack's code. The Terrain Diffusion mod sets the
    uniforms through Iris; without the mod they are 0 and td_active() is false, so a pack can fall
    back to its own weather.

    Coordinates are world block coordinates counted from uWorldOrigin (0 within a million blocks of the
    middle of the world, further out a place near the camera: a float is too coarse for the whole
    number there); heights are block y. A block is
    uWorldScaleMetersPerBlock metres wide and tall. NOT cameraPosition + player-space position:
    Iris shifts cameraPosition (x and z, by multiples of 30000 blocks) once the camera is more than
    30000 blocks from the origin, so that sum lands up to hundreds of km from where the weather is.
    Use td_world_pos(player-space position), or td_world_unshift(pack world position,
    cameraPosition) for a position a pack has already made from cameraPosition.

    The weather comes in two pages, N x N cells each, of the same fields: the near grid (from
    uWeatherGridOriginXZ, uWeatherGridWorldSize blocks across, about 80 km) and the far grid (from
    uWeatherFarOriginXZ, uWeatherFarWorldSize across, about 600 km, around the player; 0 while there
    is none). Within the near grid the near page is used, blending to the far page over its outer
    margin; beyond the far grid the far page's edge goes on. Linear filtering, clamped.

    uWeatherGridTex, 2N x N: the near page (x < N), the far page (x >= N); one texel per cell:
        R  cloud cover of the low and towering cloud, and storm intensity, 0..1
        G  height of the cloud tops: 0 at uCloudBaseAltitudeY, 1 at uCloudTopAltitudeY (anvils)
        B  rain or snow reaching the ground (rain shafts), 0..1
        A  air temperature at the ground, (degC + 40) / 80; below 0.5 it is freezing
    uCloudLayersTex, 6N x N: three blocks of N per page, the near page's first. Block 0:
        R  form of the low cloud: 0 heaps (cumulus), 0.5 a lumpy layer (stratocumulus), 1 a smooth
           sheet (stratus; nimbostratus where it rains)
        G  middle cloud, 3 to 6 km: altocumulus, altostratus where thick or over steady rain, 0..1
        B  high cloud, 7 to 12 km: cirrus, cirrostratus where thick, cirrocumulus in patches, 0..1
        A  lenticular (wave) clouds downwind of mountains in a strong, stable wind, 0..1
    block 1: how the cloud is organised, 0..1 each:
        R  anvil cover (thunderstorm tops blown downwind)
        G  cloud streets: heaped cloud in rows along the low wind
        B  open cells: rings of heaped cloud around clear middles, 10 to 40 km across
        A  trapped lee waves: bands of cloud across the low wind
    block 2: RG the low wind (m/s, x east, z south) as 0.5 + v / 80; BA the way to the nearest storm (td_find_storm).
    (The older single-page layout, uWeatherGridTex N x N and uCloudLayersTex 2N x N holding blocks
    0 and 1, still works: there is then no far page, no organisation and no local wind.)
    They move with the weather and reach far beyond uDhRenderDistanceBlocks: clouds and storms stay
    in sight far beyond the drawn terrain.

    uCloudShapeTex and uCloudDetailTex are tiling 3D noise (see the mod's CloudNoise): R
    Perlin-Worley and GBA cellular noise at 4, 8 and 16 cells; and RGB cellular noise at 4, 8 and
    16 cells, A Perlin noise.

    uLightningTex holds up to 16 lightning flashes (uLightningCount of them), one column each. Row 0:
    xyz where the light is (block coordinates; a cloud-to-cloud discharge: where its light has run
    to), w its brightness now (about 0..3, the player's flash setting applied). Row 1: x its type
    (0 inside a cloud, 1 to the ground, 2 cloud to cloud), y the ground under a ground flash (block
    y; cloud to cloud: x of its start), z (cloud to cloud) z of its start, w how far its light
    spreads in cloud (blocks). Read with texelFetch.

    uTempGrade drives a colour grade that follows the air temperature where the player stands
    (td_temperature_grade, td_haze_scale, td_heat_shimmer_offset): a pack applies it in linear
    light before its tone mapping. It is all 0 (no change) without the mod or with it turned off.

    This file is part of the Terrain Diffusion mod (MIT licence).
*/

#if !defined TD_WEATHER_GLSL
#define TD_WEATHER_GLSL
#define TD_WEATHER
#define TD_CLOUD_TYPES

// What a program leaves out (define it before the include). A linker works through every function it is given, used or
// not, with all the calls in them: the clouds are most of this file, and a program that only wants its fog or wind
// compiles many times faster without them. Nothing defined: all there.
//   TD_NO_CLOUD_DRAWING  no td_render_clouds, td_march and what only they need
//   TD_NO_CLOUD_SHADOW   no td_ground_shadow, td_sun_transmittance and td_density (td_sun_transmittance_fast stays)
//   TD_NO_MARCH          only td_march, the older call, left out
//   TD_SMALL_MAP         for a small map of the sky, drawn with detail 0: without the fine billows, and the higher layers
//                        shade what is under them by their mean (td_upper_shade)

uniform sampler2D uWeatherGridTex;
uniform sampler2D uCloudLayersTex;
uniform sampler3D uCloudShapeTex;
uniform sampler3D uCloudDetailTex;
uniform vec2 uWeatherGridOriginXZ;
uniform vec3 uWorldOrigin;                // where the world's coordinates here are counted from (blocks, whole steps of 2^21; 0 up to a million blocks out)
uniform float uWeatherGridWorldSize;      // 0 while there is no regional weather
uniform vec2 uWeatherFarOriginXZ;         // the far grid's corner (blocks)
uniform float uWeatherFarWorldSize;       // its width (blocks), about 600 km; 0 while there is none
uniform float uWorldScaleMetersPerBlock;  // 5 at scale 6, 15 at scale 2
uniform float uCloudBaseAltitudeY;        // cloud base (lifting condensation level)
uniform float uCloudTopAltitudeY;         // tropopause: the highest storm tops
uniform float uSeaLevelY;
uniform float uDhRenderDistanceBlocks;    // how far the world is drawn: the farthest of Distant Horizons, Voxy, view distance
uniform vec2 uWorldCurve;                 // how the drawn ground sinks with distance (td_drop): x 1 / (2 R) per block, 0 flat; y see there
uniform vec2 uWindVector;                 // mean wind where the player is, m/s (x east, y = world z south)
uniform float uWindGust;                  // how far the gust now exceeds the mean, m/s
uniform vec3 uLightningFlashPos;          // where the last flash lit the cloud
uniform float uLightningFlashIntensity;   // 0..1
uniform sampler2D uLightningTex;          // RGBA32F 16 x 2: the flashes now (see td_flash_light)
uniform float uLightningCount;            // how many of its texels hold flashes (0: use uLightningFlashPos)
uniform float uLightningAmbient;          // how much the flashes light the land around the player, 0..3
uniform float uWeatherActive;             // 1 when the world runs Terrain Diffusion's regional weather
uniform vec4 uWeatherHere;                // over the player: cloud (R), cloud tops (G), degC, humidity 0..1
uniform vec2 uCloudDriftXZ;               // how far the clouds have drifted (blocks), for noise: the low layer
uniform vec2 uCloudDriftMidXZ;            // the same for the middle layer (Ac/As), with its own wind
uniform vec2 uCloudDriftHighXZ;           // the same for the high layer (Ci/Cs), with its own wind
uniform vec4 uCloudDriftVelMH;            // how fast they drift now (blocks/s): xy the middle layer, zw the high layer
uniform vec2 uAirDriftXZ;                 // how far the air near the ground has moved (blocks); wraps only at 2^20
uniform vec2 uDew;                        // x dew on open surfaces 0..1 (a wet sheen at dawn), y the share of it that is hoar frost
uniform sampler2D uGroundFogTex;          // fog lying on the ground (radiation fog in valleys, sea fog): R 0..1, G top ((m + 500) / 6000)
uniform vec4 uGroundFogBox;               // its texture's NW corner (xy, blocks) and size (zw, blocks), fixed to the ground; 0 = none
uniform vec2 uWindOffsetXZ;               // how far the air near the ground has moved (blocks), wraps
uniform float uWindPhase;                 // flutter phase in cycles, faster in more wind, wraps
uniform vec2 uCloudUpperWind;             // wind at the cloud tops (m/s): cirrus streaks and anvils follow it
uniform vec4 uCloudQuality;               // x view steps, y light steps, z fine detail 0..1
uniform vec4 uCloudOptions;               // x shadows on the ground 0/1, y reach (blocks), z noise ready 0/1, w replace the pack's clouds 0/1 (2: and the weather is on its way)
uniform vec4 uTempGrade;                  // x air degC over the player (smoothed ~25 s), y grade strength 0..1 (0 off, indoors,
                                          // underwater), z heat shimmer 0..1 (hot, dry, clear, outdoors), w seconds (wraps every 20 pi s)
uniform vec4 uPrecipSlant;                // x,y rain slant (horizontal blocks per block of fall, downwind), z snow slant,
                                          // w 1 = the mod already slants the weather geometry by the wind (drop the pack's tilt)
uniform vec2 uCloudMidWind;               // wind of the middle cloud layer (m/s, about 4 km): with uCloudUpperWind the shear
                                          // that bends fall streaks and cirrus hooks
uniform vec4 uCloudAir;                   // the free troposphere over the player: x static stability d(theta)/dz (K/km),
                                          // y relative humidity 0..1, z bulk Richardson number 850-500 hPa, w 500-250 hPa
                                          // (all 0: not known)
uniform vec4 uCloudTurnLow;               // the patterns drawn along the wind aloft: xy their direction, zw their offset (metres), as
uniform vec4 uCloudTurnMid;               // td_turn takes them, in the low, the middle and the high layer's drifting air,
uniform vec4 uCloudTurnHigh;
uniform vec4 uCloudTurnMidShear;          // those across the shear aloft in the middle and the high layer's,
uniform vec4 uCloudTurnHighShear;
uniform vec4 uAirTurn;                    // and those along the wind near the ground in the air there (uAirDriftXZ)
uniform float uCloudMixedM;               // depth of the mixed layer: the cloud base over the ground (metres; 0: not known)
uniform vec4 uSkyContext;                 // x the camera's latitude (degrees, north +), y day of the year (0..365), z the
                                          // sun's altitude (degrees), w 1 when known: the clouds of the middle atmosphere

// --- the camera's true world position --------------------------------------------------------

#if !defined TD_NO_CAMERA_UNIFORMS && !defined TD_CAMERA_INT_DECLARED
#define TD_CAMERA_INT_DECLARED
uniform ivec3 cameraPositionInt;          // Iris: floor of the camera's world position, not shifted
uniform vec3 cameraPositionFract;         // Iris: the rest of it, 0..1
#endif

/*
    Iris hands packs a cameraPosition that it shifts by multiples of 30000 blocks in x and z once
    the camera is more than 30000 blocks out (or jumps more than 1000), to keep the pack's float
    maths precise (Iris' CameraUniforms.CameraPositionTracker). The weather's uniforms are in true
    world coordinates, so every weather lookup takes its position from cameraPositionInt and
    cameraPositionFract instead, which Iris leaves unshifted.

    Precision: a float tells every 1/16 block apart around 1 000 000 blocks, but only every half one
    around 5 000 000 and every second one around 20 000 000. So the mod counts every place it hands
    to a shader from uWorldOrigin, never much more than a million blocks from the camera; it is taken off
    in whole numbers here, and the small terms are added together before the large one. The sum is
    off by about one float step of the result: far below the weather's texels (hundreds
    of blocks) and the ground fog's. Patterns with a short repeat (td_wind_displacement) take the position from
    td_world_pos_wrapped, which drops whole repeats in integer maths first and stays precise
    anywhere.
*/

// World position of a player-space position (relative to the camera, as gbufferModelViewInverse gives it)
vec3 td_world_pos(vec3 scene_pos) {
    return vec3(cameraPositionInt - ivec3(uWorldOrigin)) + (cameraPositionFract + scene_pos);
}

// True world position of a position a pack made as cameraPosition + player-space position
vec3 td_world_unshift(vec3 pack_world_pos, vec3 pack_camera_position) {
    return td_world_pos(pack_world_pos - pack_camera_position);
}

// x mod period, 0 <= result < period, for any int x (GLSL leaves % of a negative number undefined)
int td_imod(int x, int period) {
    int m = x - period * int(floor(float(x) / float(period)));
    if (m < 0) m += period;
    if (m >= period) m -= period;
    return m;
}

// World position of a player-space position, with x and z taken mod `period` blocks (whole repeats
// dropped in integer maths first): the same as td_world_pos for a pattern repeating every `period`
// blocks, and precise however far out the camera is.
vec3 td_world_pos_wrapped(vec3 scene_pos, int period) {
    vec3 c = vec3(float(td_imod(cameraPositionInt.x, period)), float(cameraPositionInt.y),
                  float(td_imod(cameraPositionInt.z, period)));
    return c + (cameraPositionFract + scene_pos);
}

// The same for a position a pack made as cameraPosition + player-space position
vec3 td_world_unshift_wrapped(vec3 pack_world_pos, vec3 pack_camera_position, int period) {
    return td_world_pos_wrapped(pack_world_pos - pack_camera_position, period);
}

// td_wind_displacement repeats every this many blocks in x and z (uWindOffsetXZ wraps with it)
const int TD_WIND_REPEAT = 4608;

// --- basics ---------------------------------------------------------------------------------

float td_saturate(float x) { return clamp(x, 0.0, 1.0); }
float td_lstep(float a, float b, float x) { return clamp((x - a) / (b - a), 0.0, 1.0); }
float td_remap(float v, float lo, float hi, float new_lo, float new_hi) {
    return new_lo + (v - lo) / max(hi - lo, 1e-5) * (new_hi - new_lo);
}
float td_mpb() { return max(uWorldScaleMetersPerBlock, 0.05); }
uniform float uWaveMetresPerBlock;       // metres per block the waves are drawn at (1 = the player's scale)
float td_wave_mpb() { return uWaveMetresPerBlock > 0.0 ? uWaveMetresPerBlock : td_mpb(); }

// Whether there is regional weather to draw.
bool td_active() { return uWeatherGridWorldSize > 0.0; }

// Whether there is a far page (uWeatherGridTex twice as wide as high, and a far grid).
bool td_has_far() {
    if (uWeatherFarWorldSize <= 0.0) return false;
    ivec2 s = textureSize(uWeatherGridTex, 0);
    return s.x >= 2 * s.y;
}

// How far the world is drawn, in blocks (at least 256).
float td_horizon() { return max(uDhRenderDistanceBlocks, 256.0); }

// 1 nearby, fading to 0 towards the edge of the drawn world (no hard cut at the last chunk).
float td_horizon_fade(float horizontal_distance) {
    float d = td_horizon();
    return 1.0 - smoothstep(0.8 * d, 1.1 * d, horizontal_distance);
}

// How far the clouds reach (blocks): to the grid's edge, where they fade out, and at least as far
// as the drawn world; no further than the player's setting.
float td_cloud_reach() {
    float r = max(td_horizon(), td_active() ? 0.5 * uWeatherGridWorldSize : 0.0);
    // with a far page, out to where the haze hides all (as td_far_reach), within the far grid
    if (td_active() && td_has_far()) r = max(r, min(0.5 * uWeatherFarWorldSize, 150000.0 / td_mpb()));
    return uCloudOptions.y > 0.0 ? min(r, max(uCloudOptions.y, td_horizon())) : r;
}

// How far td_render_clouds draws (blocks): the setting, else 150 km, where the haze hides all.
float td_far_reach() {
    float r = uCloudOptions.y > 0.0 ? uCloudOptions.y : 150000.0 / max(uWorldScaleMetersPerBlock, 0.05);
    return max(r, td_horizon());
}

/*
    How much air (metres) counts between the viewer and something metres away. Real air hides cloud beyond
    some 150 km; a player who sets the clouds further off than that asks to see them, so from 60 km on the
    air is thinned: with the setting at 300 km a cloud at that distance shows as one at 100 km does (at
    225 km: as 125 km). Nearer cloud, and every setting up to 150 km, are as they were.
*/
float td_air_metres(float metres) {
    float reach = min(uCloudOptions.y * max(uWorldScaleMetersPerBlock, 0.05), 300000.0);
    if (reach <= 150000.0 || metres <= 60000.0) return metres;
    float seen = 150000.0 - (reach - 150000.0) / 3.0;
    return 60000.0 + (metres - 60000.0) * (seen - 60000.0) / (reach - 60000.0);
}

// --- the weather grids -----------------------------------------------------------------------

// Grid coordinates of world (x, z), 0..1 across the near grid and across the far grid.
vec2 td_near_uv(vec2 xz) { return (xz - uWeatherGridOriginXZ) / max(uWeatherGridWorldSize, 1.0); }
vec2 td_far_uv(vec2 xz) { return (xz - uWeatherFarOriginXZ) / max(uWeatherFarWorldSize, 1.0); }

// 1 inside a grid (grid coordinates uv), fading to 0 over its outer eighth.
float td_edge_fade(vec2 uv) {
    vec2 d = min(uv, 1.0 - uv);
    return smoothstep(0.0, 0.12, min(d.x, d.y));
}

// Texture coordinates of grid coordinates uv in block b of a texture nb blocks wide (n texels
// each), kept half a texel inside the block, so that blocks and pages never bleed into each other.
vec2 td_block_uv(vec2 uv, float b, float nb, float n) {
    uv = clamp(uv, vec2(0.5 / n), vec2(1.0 - 0.5 / n));
    return vec2((uv.x + b) / nb, uv.y);
}

// Blocks per page in uCloudLayersTex: 3, or 2 in the older single-page layout.
float td_layer_blocks() {
    ivec2 s = textureSize(uCloudLayersTex, 0);
    return s.x >= 6 * s.y ? 3.0 : 2.0;
}

// Texture coordinates of world (x, z) in the near page of uWeatherGridTex (as packs read it).
vec2 td_grid_uv(vec2 xz) {
    ivec2 s = textureSize(uWeatherGridTex, 0);
    float n = float(s.y);
    return td_block_uv(td_near_uv(xz), 0.0, float(s.x) / n, n);
}

// 1 inside the near grid, fading to 0 over its outer eighth (with td_grid_uv, for packs that read
// the near page only; td_paged reads the far page beyond it).
float td_grid_weight(vec2 xz) {
    if (!td_active()) return 0.0;
    return td_edge_fade(td_near_uv(xz));
}

/*
    Block b (of bpp per page) of tex at world (x, z): the near page inside the near grid, blending
    to the far page over the near grid's outer margin, the far page beyond it, its edge texels
    going on past its edge (with no far page, the near page's). fade: 1 where a page covers the
    point, falling to 0 past the far grid's edge (the near grid's, with no far page).
*/
vec4 td_paged(sampler2D tex, float b, float bpp, vec2 xz, out float fade) {
    ivec2 s = textureSize(tex, 0);
    float n = float(s.y), nb = float(s.x) / n;
    vec2 un = td_near_uv(xz);
    float wn = td_edge_fade(un);
    fade = wn;
    if (wn >= 1.0 || nb < 2.0 * bpp || !td_has_far()) return textureLod(tex, td_block_uv(un, b, nb, n), 0.0);
    vec2 uf = td_far_uv(xz);
    vec4 f = textureLod(tex, td_block_uv(uf, bpp + b, nb, n), 0.0);
    fade = max(wn, td_edge_fade(uf));
    if (wn <= 0.0) return f;
    return mix(f, textureLod(tex, td_block_uv(un, b, nb, n), 0.0), wn);
}

// Whether the grid's weather goes on past its edge (to the horizon, as at the edge) rather than
// fading out there for a pack's own weather to take over. On while td_render_clouds draws all layers.
bool td_beyond = false;

// The weather at world (x, z): RGBA as in uWeatherGridTex, with RGB fading out at the edge.
vec4 td_sample(vec2 xz) {
    if (!td_active()) return vec4(0.0, 0.0, 0.0, 0.6);
    float fade;
    vec4 w = td_paged(uWeatherGridTex, 0.0, 1.0, xz, fade);
    return td_beyond ? w : vec4(w.rgb * fade, w.a);
}

// Texture coordinates of world (x, z) in block half_index of the near page of uCloudLayersTex.
vec2 td_layers_uv(vec2 xz, float half_index) {
    ivec2 s = textureSize(uCloudLayersTex, 0);
    float n = float(s.y);
    return td_block_uv(td_near_uv(xz), half_index, float(s.x) / n, n);
}

// The cloud layers at world (x, z), as block 0 of uCloudLayersTex, fading out at the edge.
vec4 td_layers(vec2 xz) {
    if (!td_active()) return vec4(0.5, 0.0, 0.0, 0.0);
    float fade;
    vec4 l = td_paged(uCloudLayersTex, 0.0, td_layer_blocks(), xz, fade);
    return td_beyond ? l : vec4(l.r, l.gba * fade);
}

// The anvils and the organisation at world (x, z), as block 1: R how much anvil spreads overhead
// (blown downwind from storm tops), G cloud streets, B open cells, A lee waves.
vec4 td_anvils(vec2 xz) {
    if (!td_active()) return vec4(0.0);
    float fade;
    vec4 a = td_paged(uCloudLayersTex, 1.0, td_layer_blocks(), xz, fade);
    return td_beyond ? a : a * fade;
}

// The low wind at world (x, z), m/s (x east, y = world z south); the player's without a local one.
vec2 td_wind(vec2 xz) {
    float bpp = td_layer_blocks();
    if (!td_active() || bpp < 3.0) return uWindVector;
    float fade;
    return (td_paged(uCloudLayersTex, 2.0, bpp, xz, fade).rg - 0.5) * 80.0;
}

float td_celsius(vec4 w) { return w.a * 80.0 - 40.0; }

// Height of the cloud tops (block y) for a sample.
float td_cloud_top(vec4 w) { return mix(uCloudBaseAltitudeY, uCloudTopAltitudeY, w.g); }

// Direction the wind blows towards (x, z), never zero.
vec2 td_wind_dir() {
    float l = length(uWindVector);
    return l > 0.01 ? uWindVector / l : vec2(0.8, 0.6);
}

// Direction of the wind at the cloud tops, never zero.
vec2 td_upper_dir() {
    float l = length(uCloudUpperWind);
    return l > 0.01 ? uCloudUpperWind / l : td_wind_dir();
}

// The middle layer's wind (m/s); without it, halfway between the low wind and the wind aloft.
vec2 td_mid_wind() {
    return dot(uCloudMidWind, uCloudMidWind) > 1e-4 ? uCloudMidWind : 0.5 * (1.4 * uWindVector + uCloudUpperWind);
}

/*
    The free troposphere over the player (uCloudAir, with neutral values where it is not known): x
    static stability d(theta)/dz (K/km; a moist adiabat at mid levels is about 3.5-4.5, so less is
    conditionally unstable), y relative humidity, z and w the bulk Richardson numbers
    Ri = N^2 dz^2 / dU^2 of the 850-500 and 500-250 hPa layers (Kelvin-Helmholtz billows need
    Ri < 1/4 in a thin layer; the bulk number over kilometres runs some times higher).
*/
vec4 td_air() {
    return vec4(uCloudAir.x > 0.0 ? uCloudAir.x : 4.0, uCloudAir.y > 0.0 ? uCloudAir.y : 0.5,
                uCloudAir.z > 0.0 ? uCloudAir.z : 20.0, uCloudAir.w > 0.0 ? uCloudAir.w : 20.0);
}

/*
    q (metres from the world's origin, moving with a layer) along (x) and across (y) a pattern's direction. A world is
    thousands of kilometres wide: turned about its origin by one degree, a pattern 7000 km from there jumps by 120 km. So
    the mod turns them about the player: the offset f.zw makes up for each turn, and overhead the pattern stays where it
    was. For the same reason no pattern may be read at q times or over anything that changes from place to place or in time
    (the cover, the depth of a layer, noise): a hundredth more or less is 70 km out there, and it tears into wood grain.
    Displace by metres (bounded), or blend between fixed scales.
*/
vec2 td_turn(vec4 f, vec2 q) {
    if (dot(f.xy, f.xy) < 0.25) f = vec4(td_upper_dir(), 0.0, 0.0);
    return vec2(dot(q, f.xy), dot(q, vec2(-f.y, f.x))) + f.zw;
}

// Heights in metres above sea level, and back to block y.
float td_alt(float y) { return (y - uSeaLevelY) * td_mpb(); }
float td_y(float metres) { return uSeaLevelY + metres / td_mpb(); }
float td_base_m() { return td_alt(uCloudBaseAltitudeY); }
float td_tropo_m() { return max(td_alt(uCloudTopAltitudeY), td_base_m() + 2500.0); }
// The middle layer (altocumulus, altostratus, lenticular) and the high one (cirrus).
const float TD_MID_THICK = 2000.0;
float td_mid_base_m() { return max(td_base_m() + 1400.0, 0.3 * td_tropo_m()); }
float td_high_m() { return max(0.82 * td_tropo_m(), td_mid_base_m() + TD_MID_THICK + 1500.0); }

/*
    The round Earth: what is drawn at horizontal distance d from the eye sinks by d^2 / (2 R). All positions here
    are relative to the eye with y up (Iris' "player" or "scene" space; the world itself is flat, and so are shadow maps,
    light volumes and every lookup by position). A program that draws a thing takes td_sink of its true position on the
    way to the screen, and nowhere else; one that reads a position back from the depth buffer gets the sunken one, right
    for all that is about directions and the screen, and takes td_raise of it to ask what lies there.
    uWorldCurve is set by the mod's World Curvature: x 0 off, else the real 1 / (2 R) or, in "Stronger", more of it, out
    to the squared distance y (the edge of the drawn world and a little beyond), past which the drop stays what it is there.
*/
float td_drop(vec2 xz) { return uWorldCurve.x * min(dot(xz, xz), uWorldCurve.y); }
vec3 td_sink(vec3 p) { return vec3(p.x, p.y - td_drop(p.xz), p.z); }
vec3 td_raise(vec3 p) { return vec3(p.x, p.y + td_drop(p.xz), p.z); }
// td_sink for a view-space position, by the view matrix that takes scene space to view space.
vec3 td_sink_view(vec3 v, mat4 view) {
    vec3 p = v - view[3].xyz, up = view[1].xyz;
    vec3 flat_p = p - up * dot(p, up);
    return v - up * (uWorldCurve.x * min(dot(flat_p, flat_p), uWorldCurve.y));
}

// How far the ground curves away below a point at horizontal distance d (blocks), in blocks: the clouds and the rain
// lie on the round Earth whatever is set for the ground, and sink with the ground where that sinks more.
float td_curve_extra() {
    float real = td_mpb() / 1.2742e7;
    return uWorldCurve.x > 1.01 * real ? uWorldCurve.x - real : 0.0;
}
float td_curve(float d) {
    float m = d * td_mpb();
    return m * m / (2.0 * 6.371e6) / td_mpb() + td_curve_extra() * min(d * d, uWorldCurve.y);
}

// Where a ray crosses the level y on the round Earth (blocks along it; the ground falls away as td_curve has it): the
// first time (far false) or the last. 1e9: never.
float td_to_level(vec3 origin, vec3 dir, float y, bool far) {
    float h2 = max(dot(dir.xz, dir.xz), 1e-6), extra = td_curve_extra();
    float k = h2 * (td_mpb() / 1.2742e7 + extra), up = y - origin.y;
    float disc = dir.y * dir.y + 4.0 * k * up;
    float t = 1e9;
    if (disc >= 0.0) {
        disc = sqrt(disc);
        t = up >= 0.0 || far ? (abs(dir.y + disc) > 1e-9 ? 2.0 * up / (dir.y + disc) : 1e9) : 2.0 * up / (dir.y - disc);
        if (t < 0.0) t = 1e9;
    }
    if (extra <= 0.0 || t * t * h2 <= uWorldCurve.y) return t;
    // past where the ground's extra curve ends: the real one alone, from that much lower
    up -= extra * uWorldCurve.y;
    k = h2 * td_mpb() / 1.2742e7;
    disc = dir.y * dir.y + 4.0 * k * up;
    if (disc < 0.0) return 1e9;
    disc = sqrt(disc);
    float t_end = sqrt(uWorldCurve.y / h2);
    float late = dir.y <= 0.0 ? (disc - dir.y) / (2.0 * k) : 2.0 * up / max(dir.y + disc, 1e-9);
    float soon = dir.y <= 0.0 ? 2.0 * up / min(dir.y - disc, -1e-9) : -(dir.y + disc) / (2.0 * k);
    t = far || soon < t_end ? late : soon;
    return t >= t_end ? t : 1e9;
}
// The stretch of a ray between the levels y0 and y1 (blocks along it; x > y: none).
vec2 td_between(vec3 origin, vec3 dir, float y0, float y1) {
    if (origin.y < y0) return vec2(td_to_level(origin, dir, y0, false), td_to_level(origin, dir, y1, false));
    if (origin.y > y1) {
        vec2 r = vec2(td_to_level(origin, dir, y1, false), td_to_level(origin, dir, y0, false));
        // (it comes down into the layer but not through it: out again where it rises above it)
        if (r.y > 1e8 && r.x < 1e8) r.y = td_to_level(origin, dir, y1, true);
        return r;
    }
    float down = dir.y < 0.0 ? td_to_level(origin, dir, y0, false) : 1e9;
    return vec2(0.0, min(down, td_to_level(origin, dir, y1, false)));
}

// --- noise ----------------------------------------------------------------------------------

uvec3 td_pcg3(uvec3 v) {
    v = v * 1664525u + 1013904223u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y;
    v ^= v >> 16u;
    v.x += v.y * v.z; v.y += v.z * v.x; v.z += v.x * v.y;
    return v;
}

float td_hash(ivec3 c) { return float(td_pcg3(uvec3(c)).x) * (1.0 / 4294967296.0); }

// Cheaper hashes for the noise (float arithmetic only, after Dave Hoskins' "hash without sine"):
// one, two or four values 0..1 for integer coordinates c.
vec4 td_hash4(vec3 c) {
    vec4 p = fract(c.xyzx * vec4(0.1031, 0.1030, 0.0973, 0.1099));
    p += dot(p, p.wzxy + 33.33);
    return fract((p.xxyz + p.yzzw) * p.zywx);
}
float td_hash1(ivec3 c) {
    vec3 p = fract(vec3(c) * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}
vec2 td_hash2(ivec3 c) {
    vec3 p = fract(vec3(c) * vec3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yzx + 33.33);
    return fract((p.xx + p.yz) * p.zy);
}

// Value noise, 0..1. (td_hash1 at the eight corners at once: they share most of its arithmetic)
float td_noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = p - i;
    vec3 u = f * f * (3.0 - 2.0 * f);
    vec3 lo = fract(i * 0.1031), hi = fract((i + 1.0) * 0.1031);
    vec4 x = vec4(lo.x, hi.x, lo.x, hi.x), z = vec4(lo.zz, hi.zz);
    vec4 d = 2.0 * x * z + 31.32 * (x + z);
    vec4 a = d + lo.y * (lo.y + 31.32), b = d + hi.y * (hi.y + 31.32);
    a = fract((x + lo.y + 2.0 * a) * (z + a));
    b = fract((x + hi.y + 2.0 * b) * (z + b));
    a = mix(a, b, u.y);
    a.xy = mix(a.xy, a.zw, u.z);
    return mix(a.x, a.y, u.x);
}

// 2D value noise, 0..1 (salt picks an independent one), and two at once.
float td_noise2(vec2 p, int salt) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * (3.0 - 2.0 * f);
    vec2 lo = fract(i * 0.1031), hi = fract((i + 1.0) * 0.1031);
    float z = fract(float(salt) * 0.1031);
    vec4 x = vec4(lo.x, hi.x, lo.x, hi.x), y = vec4(lo.yy, hi.yy);
    vec4 d = 2.0 * x * z + 31.32 * (x + z) + y * (y + 31.32);
    d = fract((x + y + 2.0 * d) * (z + d));
    d.xy = mix(d.xy, d.zw, u.y);
    return mix(d.x, d.y, u.x);
}
vec2 td_noise2x2(vec2 p, int salt) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * (3.0 - 2.0 * f);
    vec2 k = vec2(0.1031, 0.1030);
    vec2 lo = fract(i * k), hi = fract((i + 1.0) * k);
    float z = fract(float(salt) * 0.0973);
    vec4 x = vec4(lo.x, hi.x, lo.x, hi.x), y = vec4(lo.yy, hi.yy);
    vec4 d = x * y + (y + x) * z + 33.33 * (x + y + z);
    vec4 a = fract((x + y + 2.0 * d) * (z + d)), b = fract((x + z + 2.0 * d) * (y + d));
    a.xy = mix(a.xy, a.zw, u.y);
    b.xy = mix(b.xy, b.zw, u.y);
    return vec2(mix(a.x, a.y, u.x), mix(b.x, b.y, u.x));
}

/*
    Cellular noise at p (one cell per unit; salt picks an independent one): random points, one per
    cell of a grid, and the plane split between them. x the distance to the nearest point, y to the
    second nearest less x (0 on the walls between cells), z to the third nearest less x (0 where
    three cells meet), w a hash of the nearest cell, 0..1. jit: how far the points stray from
    their cells' middles (0.8: within 0.1..0.9 of the cell; 1: anywhere in it, so that the
    grid never shows, at the cost of a rare error in y and z).
*/
vec4 td_cells(vec2 p, int salt, float jit) {
    vec2 i = floor(p), f = p - i;
    float d1 = 9.0, d2 = 9.0, d3 = 9.0, id = 0.0;
    for (int k = 0; k < 9; k++) {
        vec2 c = vec2(float(k % 3 - 1), float(k / 3 - 1));
        vec2 h = td_hash2(ivec3(ivec2(i + c), salt));
        vec2 r = c + 0.5 + jit * (h - 0.5) - f;
        float d = dot(r, r);
        if (d < d1) { d3 = d2; d2 = d1; d1 = d; id = fract(h.x * 31.7 + h.y * 17.3); }
        else if (d < d2) { d3 = d2; d2 = d; }
        else if (d < d3) d3 = d;
    }
    d1 = sqrt(d1);
    return vec4(d1, sqrt(d2) - d1, sqrt(d3) - d1, id);
}

/*
    Parallel lines over the plane at q (metres): 1 on a line, 0 midway between, along direction dir
    (unit), about sp metres apart. Where the direction and the spacing change from place to place a
    pattern drawn along them would bunch up far from where it starts, so it is drawn instead for
    the two nearest of twelve fixed directions and of a ladder of spacings (sp0 x 1.25^i), each
    with its own phase, and the nearer ones win: the lines fork and join where the wind turns or
    the spacing changes, as rows of cloud do.
*/
// (td_lines also leaves here the lines that won: their normal, spacing, phase at q (cycles) and
// weight, so the value can be had at points nearby for one cosine)
vec2 td_lines_n = vec2(0.0);
vec3 td_lines_xw = vec3(0.0, 1.0, 0.0);
float td_lines(vec2 q, vec2 dir, float sp, float sp0, int salt, vec2 jitter) {
    // (jitter, -0.5..0.5, smooth: moves the changeovers about, so they never run straight)
    float a = atan(dir.y, dir.x);
    a = (a < 0.0 ? a + 3.14159265 : a) * (12.0 / 3.14159265) + jitter.x;    // 0..12
    float ia = floor(a), ta = smoothstep(0.25, 0.75, a - ia);
    float sb = log2(max(sp / sp0, 1.0)) * 3.1062837 + 1.5 * jitter.y;     // per 1.25 times the spacing
    float is = floor(sb), ts = smoothstep(0.25, 0.75, sb - is);
    float v = 0.0;
    td_lines_xw = vec3(0.0, 1.0, 0.0);
    for (int k = 0; k < 4; k++) {
        float wgt = ((k & 1) == 0 ? 1.0 - ta : ta) * ((k >> 1) == 0 ? 1.0 - ts : ts);
        if (wgt <= 0.0) continue;
        float ai = mod(ia + float(k & 1), 12.0), si = max(is + float(k >> 1), 0.0);
        float ang = ai * 0.26179939;
        vec2 n = vec2(-sin(ang), cos(ang));
        float spk = sp0 * exp2(si * 0.32192809);
        float x = dot(q, n) / spk + td_hash1(ivec3(int(ai), int(si), salt));
        float wk = min(1.0, 2.0 * wgt);
        float vk = (0.5 + 0.5 * cos(6.2831853 * x)) * wk;
        if (vk > v) { v = vk; td_lines_n = n; td_lines_xw = vec3(x, spk, wk); }
    }
    return v;
}

// 2D value noise repeating every 256 cells, 0..1 (for patterns that slide with a wrapping offset).
float td_noise2_wrap(vec2 p) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * (3.0 - 2.0 * f);
    ivec2 c = ivec2(i);
    float a = td_hash(ivec3(c & 255, 7)), b = td_hash(ivec3((c + ivec2(1, 0)) & 255, 7));
    float d = td_hash(ivec3((c + ivec2(0, 1)) & 255, 7)), e = td_hash(ivec3((c + ivec2(1, 1)) & 255, 7));
    return mix(mix(a, b, u.x), mix(d, e, u.x), u.y);
}

// Up to three octaves; detail 0 gives one.
float td_fbm(vec3 p, float detail) {
    float v = td_noise(p);
    if (detail < 0.5) return v;
    v = v * 0.6 + td_noise(p * 2.03 + 17.1) * 0.27;
    v += td_noise(p * 4.11 + 41.7) * 0.13;
    return v;
}

// Mip level for the cloud noise: coarser far away, where fine noise would only shimmer.
float td_lod = 0.0;
// How far the sample being drawn is from the viewer (metres), 0 when not drawing.
float td_view_m = 0.0;
// The least a pixel spans at the clouds (metres): 0 for a camera in perspective (a pixel then spans
// about 0.0019 of the distance); a caller drawing a top-down orthographic map sets it to the map's
// metres per pixel, so clouds smaller than a pixel are drawn as their mean, not as specks.
float td_pixel_m = 0.0;
// (how wide a pixel of the picture sees, radians: from the pack's window and field of view where it says so, else about 640
// lines of 70 degrees)
float td_px_rad = 0.0019;
// True while td_render_clouds marches towards the light (td_convective then never thins a heap to its
// mean over a pixel).
bool td_light_march = false;
// The detail wanted for the coarse billows of big far clouds (td_render_clouds sets it for the
// samples along the view ray only, not for the light), 0 otherwise.
float td_far_detail = 0.0;
// The direction towards the sun while td_render_clouds draws (0 otherwise): a storm's lobes are
// shaded on the side turned from it.
vec3 td_sun = vec3(0.0);

bool td_has_noise() { return uCloudOptions.z > 0.5; }

// Whether a patched pack (Photon) lets the weather draw every cloud in place of its own layers.
bool td_replaces_clouds() { return td_active() && uCloudOptions.w > 0.5; }
// the player was just taken to another place and the weather's grid there has not come yet
bool td_awaits_weather() { return !td_active() && uCloudOptions.w > 1.5; }
// the sky is the weather's (or a plain one, for the moment until it comes)
bool td_weather_sky() { return td_active() || td_awaits_weather(); }

// Cloud shadows on the ground wanted (the player's setting).
bool td_cloud_shadows() { return uCloudOptions.x > 0.5; }

// Extinction of thick cloud and of heavy rain (per metre).
const float TD_CLOUD_EXTINCTION = 0.035;
const float TD_RAIN_EXTINCTION = 0.0016;
// Of the middle cloud (thinner, less water) and of lenticular clouds.
const float TD_MID_EXTINCTION = 0.022;
// Optical depth straight up through the thickest high cloud (ice: thin and bright).
const float TD_HIGH_DEPTH = 0.9;

#if !defined TD_NO_CLOUD_DRAWING || !defined TD_NO_CLOUD_SHADOW     // (as far as td_extinction)
// The shape noise at uvw (one tile per unit); value noise stands in until the textures are made.
vec4 td_shape(vec3 uvw) {
    if (td_has_noise()) return textureLod(uCloudShapeTex, uvw, td_lod);
    float a = td_noise(uvw * 4.0), b = td_noise(uvw * 8.0 + 31.7), c = td_noise(uvw * 16.0 + 7.9);
    return vec4(mix(a, b, 0.3), a, b, c);
}

uniform sampler2D uCloudCellsTex;
bool td_has_pictures() { return uCloudQuality.w > 0.5 && textureSize(uCloudCellsTex, 0).x == 800; }

/*
    The patterns of layer clouds and cirrus (CloudVolumes: grown in models, 384 x 384 texels each, tiling, two side by side
    with a rim of 8 texels that goes on with the other side): 0 the cells of altocumulus and stratocumulus (evened out,
    0..1), 1 cirrus (R fibratus, G uncinus, B spissatus, A fine threads; x along the wind).
*/
vec4 td_tile(vec2 uv, float tile, float lod) {
    return textureLod(uCloudCellsTex, vec2((8.0 + 400.0 * tile + 384.0 * fract(uv.x)) / 800.0, (8.0 + 384.0 * fract(uv.y)) / 400.0), lod);
}
// One of them at uv (tiles); read at offsets chosen per patch and blended where they meet, so it never shows that it repeats.
vec4 td_pattern(vec2 uv, float tile, float lod) {
    float k = td_noise2(uv / 0.55, 3) * 8.0;
    if (!td_has_pictures()) return vec4(td_noise2(uv * 30.0, 4)) * (tile < 0.5 ? 1.0 : 0.3);
    float i = floor(k), w = smoothstep(0.35, 0.65, k - i);
    vec4 a = td_tile(uv + sin(vec2(3.0, 7.0) * i), tile, lod);
    return w > 0.0 ? mix(a, td_tile(uv + sin(vec2(3.0, 7.0) * (i + 1.0)), tile, lod), w) : a;
}
// The cells at q (metres, x along the shear), a tile `size` metres across, px metres a pixel.
vec4 td_cells_tap(vec2 q, float size, float px) {
    return td_pattern(q / size, 0.0, clamp(log2(px * 384.0 / size), 0.0, 4.0));
}

vec4 td_detail_noise(vec3 uvw) {
    if (td_has_noise()) return textureLod(uCloudDetailTex, uvw, td_lod);
    float a = td_noise(uvw * 4.0 + 3.3), b = td_noise(uvw * 8.0 + 11.1), c = td_noise(uvw * 16.0 + 5.2);
    return vec4(a, b, c, a);
}

// --- cloud and precipitation ----------------------------------------------------------------

// Set by the density functions for the light: how much light a sample scatters onward from
// where it lies in its cloud (low in the creases between billows and at the base, 1 on the
// rounded tops of the lobes). 1 for layers.
float td_inscatter = 1.0;
// Set by td_convective for the march: how far inside the nearest heaped cloud's coarse shape the
// sample lies (in its own size: about -0.15 at the outermost billows, 0.35 well inside the
// lobes; -1 with none near), so the march steps finely only through the surface.
float td_cloud_x = -1.0;
float td_cloud_r = 1000.0;      // (and its radius, metres)
// (td_convective: the shear through the cumulus layer, the middle layer's wind against the cloud base's:
// xy its direction, z 0..1 how strong, 1 from about 8 m/s)
vec3 td_cu_shear = vec3(1.0, 0.0, 0.0);
float td_cloud_sd = -1e4;       // (and how far inside its surface, metres; 1e4: other cloud)
// Pileus: how likely a rising tower here pushes a moist layer above it into a cap (td_low_cloud sets
// it, 0..1), and how far inside the nearest cap the sample is (metres; td_cu_size, -1e4 with none).
bool td_heap_on = false;        // what the density function found is a heap's, or clear: td_cloud_sd is how far inside its surface
float td_over_m = 0.0;          // metres of the same cloud overhead
float td_deck_k = 0.0;          // 1 in a layer cloud (lit by what comes down through it), 0 in a heap
bool td_layered = false;        // some other cloud or rain may stand here too (a layer, an anvil): no distance to go by
float td_pileus_k = 0.0;
float td_cap_g = -1e4;
// Set by td_convective for the light: at a heaped cloud's base, x how much of the light from the
// ground below still reaches it (the ground under a big cloud's middle lies in its shadow), y how
// near the base the sample is (1 in its lowest tens of metres: far away the haze lifts it); (1, 0)
// elsewhere.
vec2 td_base = vec2(1.0, 0.0);
// Set by td_convective for the light: how much of the sky a heap's surface here sees, by which way it
// faces: its rounded top the whole dome, its flanks about half (the rest is the cloud itself and the
// ground), so a shaded flank, lit by the sky alone, is a blue-grey darker than the sky beside it, as in
// photographs, not as bright as the sky; 1 for layers.
float td_sky_vis = 1.0;

// The shape noise at uvw without its tile showing: the tile is read at an offset chosen per
// patch (patch: a coordinate one unit per patch, from noise that never repeats), blended where two
// patches meet (after Inigo Quilez's "texture repetition").
vec4 td_shape_nt(vec3 uvw, vec2 patch_xz) {
    float k = td_noise2(patch_xz, 3) * 8.0;
    float i = floor(k), f = k - i;
    vec4 a = td_shape(uvw + sin(vec3(3.0, 7.0, 5.0) * i));
    vec4 b = td_shape(uvw + sin(vec3(3.0, 7.0, 5.0) * (i + 1.0)));
    return mix(a, b, smoothstep(0.2, 0.8, f - 0.1 * dot(a - b, vec4(1.0))));
}

// --- organisation of the low cloud ----------------------------------------------------------

// Direction of the low wind (m/s), never zero.
vec2 td_dir_of(vec2 wind) {
    float l = length(wind);
    return l > 0.3 ? wind / l : td_wind_dir();
}

/*
    Rows of cloud streets at q (metres, moving with the clouds): 0..1, 1 along a row. Horizontal
    rolls in the boundary layer line the heaped cloud up along the low wind, the rows about 2.7
    times the layer's depth (bl metres) apart; they meander, fork and join, and break here and there.
*/
float td_rows_gaps = 1.0;
float td_street_rows(vec2 q, vec2 wind, float bl) {
    float sp = clamp(2.7 * bl, 2000.0, 8000.0);
    vec2 bend = td_noise2x2(q / 22000.0, 33) - 0.5;
    vec2 d = td_dir_of(wind);
    // (where one set of rows gives way to another, the changeover wanders at the rows' own scale,
    // so the rows fork between clouds instead of along a seam)
    vec2 jit = bend.yx + (td_noise2x2(q / 5200.0, 38) - 0.5) * 0.8;
    float rows = td_lines(q + bend * (0.55 * sp), d, sp, 2000.0, 43, jit);
    // the breaks in the rows are long along them, short across (along the fixed lines that won, td_turn)
    vec2 ln = td_lines_n;
    float gaps = smoothstep(0.15, 0.45, td_noise2(vec2(dot(q, vec2(ln.y, -ln.x)) / 9500.0, dot(q, ln) / 3000.0), 34));
    td_rows_gaps = gaps;
    return smoothstep(0.35, 0.92, rows) * gaps;
}

/*
    Open cells at q (metres, moving with the clouds): rings of heaped cloud around clear middles, the
    cells 10 to 40 km across (wider the deeper the cloud, depth metres), their walls a little
    wavy. x 0..1 on a ring, y where three cells meet (the biggest clouds stand there). Cell sizes
    come in steps of sqrt 2, blended, so the cells never bunch up where the depth changes.
*/
vec2 td_open_cells(vec2 q, float depth) {
    float sb = log2(clamp(6.5 * depth, 10000.0, 40000.0) / 10000.0) * 2.0;
    float is = floor(sb), ts = smoothstep(0.3, 0.7, sb - is);
    // the walls wander (two scales of warp, some kilometres), so the cells are of all shapes and
    // no row of them lines up
    vec2 bend = td_noise2x2(q / 7000.0, 35) - 0.5;
    vec2 wq = q + bend * 5000.0 + (td_noise2x2(q / 17000.0, 39) - 0.5) * 9000.0;
    vec2 r = vec2(0.0);
    for (int k = 0; k < 2; k++) {
        float wgt = k == 0 ? 1.0 - ts : ts;
        if (wgt <= 0.0) continue;
        float si = is + float(k);
        vec4 c = td_cells(wq / (10000.0 * exp2(0.5 * si)), 51 + int(si), 1.0);
        // the walls a few kilometres wide
        vec2 m = vec2(1.0 - smoothstep(0.12, 0.45, c.y), 1.0 - smoothstep(0.08, 0.4, c.z));
        r = max(r, m * min(1.0, 2.0 * wgt));
    }
    // the rings break here and there
    return r * mix(0.35, 1.0, smoothstep(0.2, 0.55, td_noise2(q / 6000.0, 36)));
}

/*
    Trapped lee waves at qg (world metres, standing over the ground while the wind blows through):
    0..1, 1 on a crest. Bands across the low wind, the wavelength growing with its speed (6 to 15
    km), the crests narrower than the troughs, gently curved, fanning out as the wind does.
*/
float td_lee_crests(vec2 qg, vec2 wind) {
    float lambda = clamp(570.0 * length(wind), 6000.0, 15000.0);
    vec2 bend = td_noise2x2(qg / 26000.0, 37) - 0.5;
    vec2 d = td_dir_of(wind);
    float v = td_lines(qg + bend * (0.7 * lambda), vec2(-d.y, d.x), lambda, 6000.0, 47, bend.yx);
    return smoothstep(0.55, 0.97, v);
}

/*
    How the grid's organisation o (as td_anvils: g streets, b open cells, a lee waves) arranges the
    low cloud at q (metres, moving with the clouds) and qg (world metres), in the low wind `wind`,
    for heaped cloud depth metres deep with its base at base metres:
      x  multiplies the heaped cloud's cover (rows, rings, crests; clear between)
      y  multiplies the layer cloud's cover (lee-wave crests)
      z  how strongly streets line the heaped clouds up along the low wind (rows of separate,
         roundish clouds, each at most a quarter as long again as wide)
      w  how much bigger the heaped clouds grow (where open cells meet)
*/
// (td_organise also leaves here the streets' rows at q (as td_lines leaves them), how strong they
// are and what they multiply x by at q, so that a cloud's presence can be reckoned at its middle:
// one straddling a row's edge is then smaller, or not there at all, not cut off along the edge in
// a wall; td_street_mult)
vec2 td_row_n = vec2(0.0);
vec4 td_row_x = vec4(0.0);      // phase (cycles), spacing, weight, gaps
vec2 td_row_o = vec2(0.0, 1.0); // strength (0: no streets), x's factor from them at q
vec4 td_organise(vec2 q, vec2 qg, vec4 o, vec2 wind, float depth, float base) {
    vec4 r = vec4(1.0, 1.0, 0.0, 0.0);
    td_row_o = vec2(0.0, 1.0);
    if (o.g > 0.01) {
        // (the layer the rolls fill: the cloud and the air under it; the ground's height is not
        // known here, so the base, above sea level, counts for no more than 1500 m)
        float rows = td_street_rows(q, wind, min(base, 1500.0) + depth);
        float mult = mix(1.0, mix(0.04, 2.6, rows), o.g);
        r.x *= mult;
        td_row_n = td_lines_n;
        td_row_x = vec4(td_lines_xw, td_rows_gaps);
        td_row_o = vec2(o.g, mult);
        r.z = o.g;
    }
    if (o.b > 0.01) {
        vec2 c = td_open_cells(q, depth);
        // (along a wall the cloud comes in big separate heaps, some kilometres apart, with gaps
        // between them: not one long bank)
        float heaps = smoothstep(0.35, 0.65, td_noise2(q / 3800.0, 41));
        r.x *= mix(1.0, (2.7 * c.x + 0.35 * c.y) * mix(0.3, 1.7, heaps), o.b);
        r.w = o.b * c.y;
    }
    if (o.a > 0.01) {
        float crest = td_lee_crests(qg, wind);
        r.x *= mix(1.0, mix(0.05, 2.0, crest), o.a);
        r.y *= mix(1.0, 2.4 * crest, o.a);
    }
    return r;
}

// How much more (> 1) or less cloud the streets' rows let stand dq metres from the point td_organise
// last looked at, than there (the same rows, one cosine further along).
float td_street_mult(vec2 dq) {
    if (td_row_o.x <= 0.0) return 1.0;
    float v = (0.5 + 0.5 * cos(6.2831853 * (td_row_x.x + dot(dq, td_row_n) / td_row_x.y))) * td_row_x.z;
    return mix(1.0, mix(0.04, 2.6, smoothstep(0.35, 0.92, v) * td_row_x.w), td_row_o.x) / max(td_row_o.y, 1e-3);
}

// --- heaped cloud ---------------------------------------------------------------------------

/*
    The heaped clouds are volumes of real convection: clouds grown in a large-eddy model (moist air rising from
    warm patches of ground into a stable, drier air above, mixing with it as it goes; tools/clouds in the mod's
    repository), so their shapes, towers of thermals on thermals, bites taken out by the dry air
    drawn in, torn and leaning remnants, are those of the flow, not of a formula. uCloudHeapTex holds
    TD_HEAPS of them, 4 x 4 tiles side by side, height upwards: R how far inside its surface a point is (in its
    radius: +-TD_HEAP_RANGE), G how much of the sky the point sees through the cloud (light scattered forwards
    counted in), B how far it has mixed with the dry air round it (0 a fresh, dense thermal .. 1 a shred on
    its way out), A how much cloud lies over it (in radii, / 1.5).
*/
uniform sampler3D uCloudHeapTex;
const float TD_HEAP_RANGE = 0.2;
// (height over radius of each: humilis, mediocris, congestus, four each; two old clouds falling apart; two storms)
const float TD_HEAP_ASPECT[16] = float[16](0.986, 0.757, 0.673, 0.868, 1.305, 1.374, 1.625, 1.387, 1.578, 1.38, 1.779, 1.969, 1.028, 0.622, 0.696, 0.709);

// Distance (m) of the main march's sample: the 3D rain shafts fade out from 8 to 15 km, where the
// rain curtains (td_rain_curtains) take over. 0 elsewhere (shadows, other callers: no fade).
float td_ray_m = 0.0;

// (left here by td_heaps for the cloud a point lies deepest in, or nearest to)
vec3 td_heap_v = vec3(1.0, 0.5, 0.0);   // sky seen, how mixed, metres of cloud overhead
vec2 td_heap_m = vec2(0.0);              // metres from its middle, and a shift of its own, for its finer bulges
float td_heap_near = 1e4;                // metres to the nearest cloud a ray could meet from here
// (along the march, td_skip: where, in metres along the ray, the clouds of each size can begin at the earliest, from how
// far off the nearest was when last looked for: until there they are not looked for again)
bool td_skip = false;
bool td_storm_only = false;            // (the light inside a storm meets its volume alone)
float td_low_steps = 1.0;               // (how many times fewer the steps are than at the default)
float td_stride_cap = 1e5;             // (metres: round a storm the depth of the clouds changes within a few kilometres)
float td_free[6] = float[6](-1.0, -1.0, -1.0, -1.0, -1.0, -1.0);
bool td_heap_in = false;                 // the point lies within the bounds of one
float td_depth_hi = 0.0;                 // (as deep as the clouds may be within td_stride_cap of here, metres)
vec3 td_ray_d = vec3(0.0);               // the ray's direction there, metres per metre (y up), and the same through the
vec3 td_ray_q = vec3(0.0);               // drawn field (its slow warp), and where in the field it was last
vec3 td_last_q = vec3(0.0, 0.0, -1.0);
// Metres along a ray from o (metres from the middle, z up; direction v, vz) to an upright cylinder of radius R from the
// ground to top; 0 within, 1e5 where the ray passes it by.
float td_to_cylinder(vec2 o, float z, vec2 v, float vz, float R, float top) {
    float a = max(dot(v, v), 1e-6), b = dot(o, v), disc = b * b - a * (dot(o, o) - R * R);
    if (disc <= 0.0) return 1e5;
    disc = sqrt(disc);
    float tn = max((-b - disc) / a, 0.0), tf = (disc - b) / a;
    if (vz > 0.0) tf = min(tf, (top - z) / vz);
    else if (z > top) tn = max(tn, (top - z) / min(vz, -1e-6));
    return tf > tn ? tn : 1e5;
}
// The heap or storm the point lies deepest in, for the light's way through it: where in its volume the point lies, how that
// changes along metres (x and z), its tile; its height, the metres its distances span to either side, its radius and, a
// storm's, how much its trunk is closed; how far it leans per metre up.
vec3 td_own_p = vec3(0.0);
mat2 td_own_m = mat2(1.0);
vec2 td_own_tile = vec2(0.0), td_own_lean = vec2(0.0);
vec4 td_own_s = vec4(1.0);
void td_own_set(vec3 lz, mat2 m, vec2 tile, vec4 size, vec2 lean) {
    td_own_p = lz;
    td_own_m = m;
    td_own_tile = tile;
    td_own_s = size;
    td_own_lean = lean;
}
bool td_has_heaps() { return uCloudQuality.w > 0.5 && textureSize(uCloudHeapTex, 0).x > 64; }

/*
    The storm nearest to a point (the mod finds them in the grid and writes in every cell of block 2, B and A, the way
    to the nearest: metres east, and metres south with its core's radius / 32 km as the fraction; 0, 0: none).
*/
vec2 td_storm_c = vec2(0.0);        // its middle, world x and z (blocks)
float td_storm_r = 0.0;             // the radius of its core (metres), 0: no storm
vec3 td_storm_b = vec3(-1e4, 0.0, 1000.0), td_storm_v = vec3(1.0, 0.5, 0.0);   // (as best and td_heap_v)
float td_storm_reach = 1.0;         // how far its cloud, the anvil included, reaches from its middle (metres)
float td_storm_near = 1e5;          // metres to it at least
void td_find_storm(vec2 xz) {
    td_storm_r = 0.0;
    td_storm_near = 1e5;
    td_storm_b.x = -1e4;
    if (td_layer_blocks() < 3.0 || !td_has_heaps()) return;
    float n = float(textureSize(uCloudLayersTex, 0).y);
    vec2 u = td_near_uv(xz), o = uWeatherGridOriginXZ;
    float size = uWeatherGridWorldSize, page = 0.0;
    if (td_edge_fade(u) <= 0.0 && td_has_far()) { u = td_far_uv(xz); o = uWeatherFarOriginXZ; size = uWeatherFarWorldSize; page = 3.0; }
    vec2 c = clamp(floor(u * n), 0.0, n - 1.0);
    vec2 ba = texelFetch(uCloudLayersTex, ivec2(int((page + 2.0) * n + c.x), int(c.y)), 0).ba;
    if (ba.x == 0.0 && ba.y == 0.0) return;
    td_storm_r = fract(ba.y) * 32000.0;
    td_storm_c = o + (c + 0.5) / n * size + vec2(ba.x, floor(ba.y)) / td_mpb();
}

// The storm's cloud at world (x, z), z metres above the base under a troposphere span metres deep: a cumulonimbus grown in
// the model from the base through the tropopause, its anvil drawn out along the wind aloft, its flanking towers behind.
void td_storm_volume(vec2 xz, float z, float span, float px) {
    if (td_storm_r <= 0.0) return;
    vec2 dm = (xz - td_storm_c) * td_mpb();
    vec2 key = floor((td_storm_c - uCloudDriftXZ) * td_mpb() / 24000.0);
    vec4 hh = td_hash4(vec3(key, 77.0));
    int vi = hh.x < 0.5 ? 14 : 15;
    float top = 1.12 * span;
    float R = top / TD_HEAP_ASPECT[vi] * clamp(td_storm_r / (0.32 * top), 0.75, 1.35);
    float rl = length(dm) - 1.04 * R;
    td_storm_reach = R;
    // (metres to it at least; within its bounds its own distances, td_storm_b, tell)
    td_storm_near = max(max(rl, max(z - 1.02 * top, -z)), 0.02 * R);
    if (td_skip && !td_light_march && rl > 0.0) td_storm_near = max(td_to_cylinder(dm, z, td_ray_d.xz, td_ray_d.y, 1.04 * R, 1.05 * top), 0.02 * R);
    if (rl > 0.0 || z > 1.05 * top || z < -200.0) return;
    vec2 ad = td_upper_dir();
    vec2 l = vec2(dot(dm, ad), dot(dm, vec2(-ad.y, ad.x)) * (hh.y > 0.5 ? 1.0 : -1.0)) / (R * 1.08);
    if (max(abs(l.x), abs(l.y)) > 0.99) return;
    vec3 uvw = vec3((vec2(float(vi & 3), float(vi >> 2)) + 0.5 + 0.5 * l) * 0.25, clamp((z / top + 0.04) / 1.10, 0.01, 0.99));
    vec4 v = textureLod(uCloudHeapTex, uvw, clamp(log2(px * 45.0 / R), 0.0, 3.0));
    float g = (v.r * 2.0 - 1.0) * TD_HEAP_RANGE * R * min(1.0, top / R / TD_HEAP_ASPECT[vi]);
    // (its anvil ran out of the model's room: a round, lobed end instead of the straight side of the tile)
    float rr = length(dm) / R;
    g = min(g, R * (0.98 - rr + 0.22 * (td_noise2(dm / (0.3 * R) + 17.0, 78) - 0.7)));
    // (its trunk one body: the gaps between its updraughts, a kilometre or two wide, closed)
    g += 0.09 * R * smoothstep(0.62, 0.38, z / top) * smoothstep(0.85, 0.55, rr);
    td_storm_b = vec3(g, z / top, R);
    td_storm_v = vec3(v.g, v.b, v.a * 1.5 * R);
    float mir = hh.y > 0.5 ? 1.0 : -1.0;
    if (td_skip && !td_light_march)
        td_own_set(vec3(l, z / top), mat2(ad.x, -ad.y * mir, ad.y, ad.x * mir) / (R * 1.08), vec2(float(vi & 3), float(vi >> 2)) + 0.5,
                   vec4(top, TD_HEAP_RANGE * R * min(1.0, top / R / TD_HEAP_ASPECT[vi]), R, 0.09 * R), vec2(0.0));
    td_storm_near = 1e5;
}

/*
    How much of the storm (metres of cloud) lies between world position p and the light, from `from` metres off to 12 km:
    its volume alone, blurred to about the length of each stretch. The light's own steps are too long there to
    find every tower between: light fell through onto the shaded side in patches.
*/
float td_storm_shade(vec3 p, vec3 light_dir, float from, float span, int n) {
    vec2 dm = (p.xz - td_storm_c) * td_mpb();
    vec4 hh = td_hash4(vec3(floor((td_storm_c - uCloudDriftXZ) * td_mpb() / 24000.0), 77.0));
    int vi = hh.x < 0.5 ? 14 : 15;
    float top = 1.12 * span, R = top / TD_HEAP_ASPECT[vi] * clamp(td_storm_r / (0.32 * top), 0.75, 1.35);
    float z = td_alt(p.y) - td_base_m(), sum = 0.0, seg = 0.4 * from + 150.0, at = from;
    float scale = TD_HEAP_RANGE * R * min(1.0, top / R / TD_HEAP_ASPECT[vi]);
    vec2 ad = td_upper_dir(), tile = vec2(float(vi & 3), float(vi >> 2)) + 0.5;
    for (int j = 0; j < 7; j++) {
        if (j >= n) break;
        vec3 o = vec3(dm.x, z, dm.y) + light_dir * (at + 0.5 * seg);
        vec2 l = vec2(dot(o.xz, ad), dot(o.xz, vec2(-ad.y, ad.x)) * (hh.y > 0.5 ? 1.0 : -1.0)) / (R * 1.08);
        if (dot(l, l) > 0.98 || o.y > 1.05 * top) break;
        float g = textureLod(uCloudHeapTex, vec3((tile + 0.5 * l) * 0.25, clamp((o.y / top + 0.04) / 1.10, 0.01, 0.99)),
                             clamp(log2(seg * 32.0 / R), 0.0, 3.0)).r;
        // (with the trunk closed, as td_storm_volume has it)
        float gm = (g * 2.0 - 1.0) * scale + 0.09 * R * smoothstep(0.62, 0.38, o.y / top) * smoothstep(0.85, 0.55, length(o.xz) / R);
        sum += seg * td_saturate(gm / (0.6 * seg) + 0.25) * smoothstep(0.96, 0.75, dot(l, l));
        at += seg;
        seg *= n < 7 ? 1.9 : 1.4;
    }
    return sum;
}

/*
    The heaped clouds of one size. Each cell of a jittered grid (s metres; rot turns the grid, so the sizes'
    grids never line up) may hold one. Which volume it is, its middle, size, height, which way it is turned
    and whether it is mirrored come from a hash of the cell, so the field never repeats; whether it is
    there, and how big it grows, from the local cover (presence), so clouds shrink away towards clear sky
    instead of being cut off. Middles lie 0.25..0.75 across their cell and no cloud reaches further than half a
    cell from its middle, so only the 2x2 cells nearest the point can reach it, and nothing else lies within a
    quarter of a cell of it.
      pf, pg: how present the clouds are, from the local cover pf.x and how much the organisation gathers it,
        pg.x (td_organise's x; 0: never reckoned at the clouds' middles): saturate(pf.y pf.x + pf.z + pg.y g)
        pf.w (1 - pg.z g), g = saturate(pg.x - 1); in streets reckoned at each cloud's middle, not at the point,
      radii: smallest and largest radius (of the cell; most clouds are small, a few large),
      hr: height over radius, squattest and tallest build, z how many times taller the biggest grow where they
        tower,
      depth: how deep the air lets them grow (metres), grow: how much bigger than their radii they grow,
      sdir, stretch: they stretch along sdir, by up to 1 + stretch times.
    best keeps the cloud the point lies deepest in: x how far inside its surface (metres), y the point's height
    as a fraction of that cloud's, z its radius (metres).
*/
vec2 td_cu_lean = vec2(0.0);     // (how the heaps lean with the wind: metres per metre up)
void td_cu_size(vec2 q, float z, float s, mat2 rot, int salt, vec4 pf, vec3 pg, vec2 radii, vec3 hr,
                float depth, float strength, float storm, float spread, vec2 sdir, float stretch, float grow, float clump,
                float px, bool heaps, inout vec3 best) {
    float gat = td_saturate(pg.x - 1.0);
    float presence = td_saturate(pf.y * pf.x * (1.0 + 0.75 * clump) + pf.z + pg.y * gat) * pf.w * (1.0 - pg.z * gat);   // (at most)
    bool rowk = pf.y > 0.0 && pg.x > 0.0 && td_row_o.x > 0.0;
    if (presence <= 0.0 && !rowk) { td_heap_near = min(td_heap_near, 0.5 * s); return; }
    // (over the tallest of this size: down to them, or none any more)
    bool ray = td_skip && !td_light_march;
    float hi_k = ray ? max(td_depth_hi / max(depth, 1.0), 1.0) : 1.0;
    float cap_m = td_pileus_k > 0.0 ? 160.0 : 0.0;
    float over_z = z - 1.06 * min(max(hr.x, hr.y) * max(hr.z, 1.0) * min(radii.y * s * grow * (1.0 + spread), 0.5 * s), max(depth * hi_k, 90.0)) - cap_m - 0.03 * s;
    if (over_z > 0.0) {
        td_heap_near = min(td_heap_near, ray ? (td_ray_q.y < 0.0 ? over_z / max(-td_ray_q.y, 1e-3) + 1.0 : 1e4) : over_z);
        return;
    }
    vec2 r2 = rot * q / s;
    vec2 wr = rot * sdir;
    vec2 cell0 = floor(r2), f = r2 - cell0;
    vec2 off = vec2(f.x >= 0.5 ? 1.0 : -1.0, f.y >= 0.5 ? 1.0 : -1.0);
    // (what the four cells do not hold is at least this far off)
    vec2 m2 = 0.25 + abs(f - 0.5);
    float near = s * min(m2.x, m2.y);
    // (along a ray, as far as it stays among them, but not further than the local cover may have changed)
    vec2 rd = rot * td_ray_q.xz;
    if (ray) {
        vec2 far_side = min(off, 0.0) + 0.25 + 1.5 * step(0.0, rd);
        vec2 e = (far_side - f) / (abs(rd) + 1e-4) * (2.0 * step(0.0, rd) - 1.0);
        near = s * min(max(min(e.x, e.y), min(m2.x, m2.y)), 1.25);
    }
    for (int k = 0; k < 4; k++) {
        vec2 cell = cell0 + vec2(float(k & 1), float(k >> 1)) * off;
        vec4 hh = td_hash4(vec3(cell, float(salt)));
        vec2 d = r2 - cell - 0.25 - 0.5 * hh.xy;
        // (more or fewer than the cover has, over a few kilometres: cumulus come in clumps of all ages round the warmer
        // patches of ground, with gaps between, not strewn evenly; one value for the whole of a cloud)
        float pm = presence, ck = 1.0;
        if (clump > 0.0) ck = 1.0 + clump * 0.75 * (2.0 * smoothstep(0.2, 0.8, td_noise2((cell + 0.25 + 0.5 * hh.xy) * 0.52, 15)) - 1.0);
        if (rowk) {
            float ratio = td_street_mult(-(d * rot) * s);
            float gm = td_saturate(pg.x * ratio - 1.0);
            pm = td_saturate(pf.y * pf.x * ratio * ck + pf.z + pg.y * gm) * pf.w * (1.0 - pg.z * gm);
        } else if (clump > 0.0) {
            pm = td_saturate(pf.y * pf.x * ck + pf.z + pg.y * gat) * pf.w * (1.0 - pg.z * gat);
        }
        float member = smoothstep(hh.z - 0.15, hh.z + 0.15, pm);
        // (a ray still on its way there may find a little more cover)
        if (member <= 0.0) {
            if (!ray || pm + 0.1 < hh.z - 0.15) continue;
            member = 1e-4;
        }
        vec4 lo = fract(hh.wwwz * vec4(7.0, 49.0, 343.0, 61.0) + hh.xyzx * 0.37);
        float el = 1.0 + stretch * lo.y;
        // its size (bigger the more cloud there is; smaller where it is only just there), and its height: as
        // its build asks, the biggest taller where they tower, never past the depth convection reaches; where
        // the depth stops it, it is narrower too, down to a build of its own kind
        float R = min(mix(radii.x, radii.y, lo.z * lo.z) * s * sqrt(member) * grow * (1.0 + spread), 0.5 * s / el);
        float build = mix(hr.x, hr.y, fract(lo.x * 7.31 + hh.x * 3.17)) * mix(1.0, hr.z, lo.z);
        float dmax = depth * td_saturate(mix(0.55, 1.0, mix(lo.x, lo.z, 0.5)) * mix(0.75, 1.0, strength) + 0.12 * storm);
        float R_hi = min(R, dmax * hi_k / 0.47);
        R = min(R, dmax / 0.47);
        float top = clamp(build * R, 90.0, max(dmax, 90.0));
        // (metres from the middle, the cloud stretched along sdir)
        vec2 dm = (d - wr * (dot(d, wr) * (1.0 - 1.0 / el))) * s;
        float rl = length(dm) - 1.04 * R;
        if (rl > 0.0 || z > 1.06 * top) {
            if (ray) {
                // (its bounds, a little wider while it is not reached, for the cover may change on the way)
                vec2 v = rd - wr * (dot(rd, wr) * (1.0 - 1.0 / el));
                float cap_h = 1.06 * top + cap_m;
                float tn = td_to_cylinder(dm, z, v, td_ray_q.y, 1.04 * R_hi + 0.03 * s, 1.06 * clamp(build * R_hi, 90.0, max(dmax * hi_k, 90.0)) + cap_m + 0.03 * s);
                near = min(near, tn > 0.0 ? tn : td_to_cylinder(dm, z, v, td_ray_q.y, 1.04 * R, cap_h) + 0.01 * R + 2.0);
            } else {
                near = min(near, max(rl, z - 1.06 * top));
            }
        }
        // pileus: over a tall tower that is still rising, where a moist layer lies above its top, the air lifted
        // over the top condenses into a thin smooth cap, a hood wider than the tower's crown, arched over it
        // (a cap lasts a few minutes before the tower punches through it: about one tall tower in five)
        if (td_pileus_k > 0.0) {
            float tk_p = smoothstep(1.3, 2.0, top / R);
            float hp = fract(hh.w * 41.3 + hh.x * 3.7);
            if (tk_p > 0.0 && hp < 0.2 * td_pileus_k) {
                float rc = 0.7 * R * mix(1.0, 1.3, fract(hp * 17.1));
                float rr = length(dm) / rc;
                float zl = top + mix(-40.0, 60.0, fract(hp * 7.7)) - 0.5 * rc * rr * rr;
                float hc = mix(35.0, 75.0, fract(hp * 29.3)) * (1.0 - rr * rr);
                td_cap_g = max(td_cap_g, (hc - abs(z - zl)) * tk_p);
            }
        }
        if (rl > 0.0 || z > 1.06 * top) continue;
        td_heap_in = true;
        // which of the volumes: its kind by how tall it is for its width, one of the kind's four by the hash
        float asp = top / R;
        int kind = asp < 1.15 + 0.2 * (lo.w - 0.5) ? 0 : (asp < 1.6 + 0.2 * (lo.x - 0.5) ? 1 : 2);
        if (kind < 2 && fract(hh.w * 23.7 + hh.y * 9.1) < mix(0.3, 0.1, td_saturate(pm))) kind = 3;
        int vi = kind * 4 + int(fract(hh.w * 13.71 + hh.y * 5.13) * (kind == 3 ? 1.999 : 3.999));
        // turned: the volumes lean towards +x (the shear they grew in); in a shear theirs, else any way
        float an = 6.2831853 * fract(hh.x * 53.3 + lo.z);
        vec2 ad = vec2(cos(an), sin(an)) * (1.0 - 0.75 * td_cu_shear.z) + 1.2 * td_cu_shear.z * (rot * td_cu_shear.xy);
        ad *= inversesqrt(max(dot(ad, ad), 1e-4));
        vec2 l = vec2(dot(dm, ad), dot(dm, vec2(-ad.y, ad.x)) * (hh.w > 0.5 ? 1.0 : -1.0)) / (R * 1.08);
        if (max(abs(l.x), abs(l.y)) > 0.99) { near = min(near, max(rl, 0.02 * R)); continue; }
        vec3 uvw = vec3((vec2(float(vi & 3), float(vi >> 2)) + 0.5 + 0.5 * l) * 0.25, clamp((z / top + 0.04) / 1.10, 0.01, 0.99));
        vec4 v = !heaps ? vec4(clamp((1.0 - length(vec3(l * 1.08, (z / top - 0.2) / 0.8))) * 2.0, -1.0, 1.0) * 0.5 + 0.5, 0.8, 0.4, 0.2)
            : textureLod(uCloudHeapTex, uvw, clamp(log2(px * 45.0 / R), 0.0, 3.0));
        float g = (v.r * 2.0 - 1.0) * TD_HEAP_RANGE * R * min(1.0, asp / TD_HEAP_ASPECT[vi]);
        if (g > best.x) {
            best = vec3(g, z / top, R);
            td_heap_v = vec3(v.g, v.b, v.a * 1.5 * R);
            // (its finer bulges are read from its own middle: their scale goes by its size, td_turn)
            td_heap_m = (d * rot) * s + 9000.0 * hh.zw;
            if (ray && g > max(-60.0, td_storm_b.x)) {
                float mir = hh.w > 0.5 ? 1.0 : -1.0;
                td_own_set(vec3(l, z / top), mat2(ad.x, -ad.y * mir, ad.y, ad.x * mir) * ((mat2(1.0) - outerProduct(wr, wr) * (1.0 - 1.0 / el)) * rot) / (R * 1.08),
                           vec2(float(vi & 3), float(vi >> 2)) + 0.5, vec4(top, TD_HEAP_RANGE * R * min(1.0, asp / TD_HEAP_ASPECT[vi]), R, 0.0), td_cu_lean);
            }
        }
    }
    td_heap_near = min(td_heap_near, ray ? min(near, td_stride_cap) : near);
}

/*
    How dense the heap `best` (as td_cu_size leaves it, with td_heap_v) is at qs (metres, moving with the clouds), z metres
    above the base; px metres a pixel. Sets the distance to its surface and what the light needs. The volumes
    resolve the thermals down to a fiftieth of a cloud's width; finer, the same cascade goes on in noise: round
    bulges on bulges where the cloud is fresh, shreds and wisps where it has mixed with the dry air.
*/
float td_heap_body(vec3 best, vec2 qs, float z, float detail, float px) {
    float sd = best.x, R = best.z;
    td_cloud_x = sd / R;
    td_cloud_r = R;
    td_inscatter = 1.0;
    td_sky_vis = 1.0;
    td_base = vec2(1.0, 0.0);
    // (a pileus' cap: smooth, thin, about optical depth 2 to 4 through: the tower's top shows through a little)
    float cap = td_saturate(td_cap_g / max(25.0, 1.5 * px)) * 0.3;
    td_heap_on = true;
    // how far the finer bulges push the surface out or in at most; further off than that nothing to work out
    float T1 = clamp(0.42 * R, 130.0, mix(1300.0, 2400.0, smoothstep(5000.0, 10000.0, R)));
    float amax = 0.10 * T1;
    if (sd < -1.2 * amax || sd < -0.19 * R) {
        // (the bounds of the next leave room for its bulges, and are the way along the ray: gone all of it)
        td_cloud_sd = max(min(max(best.x > -9e3 ? sd + 0.5 * amax : -1e4, -1.08 * td_heap_near), -0.3 * px), td_cap_g);
        return cap;
    }
    // the condensation level: a little higher here and lower there over some hundreds of metres
    float zb = z - 45.0 * (detail > 0.0 ? td_noise2(qs / 420.0, 12) : 0.5);
    float wisp = td_heap_v.y;
    float det = max(detail, td_far_detail);
    float shred = 0.0, lobe = 0.6;
#if !defined TD_SMALL_MAP
    if (det > 0.0 && sd < amax + 120.0) {
        vec3 p3 = vec3(qs.x, z, qs.y);
        vec4 da = td_detail_noise(p3 / T1);
        // round bulges, each octave half the size of the last, pushing the surface out or in by a third of their
        // own size; an octave fades out as it shrinks to a couple of pixels (it would only sparkle)
        vec3 cs = T1 * vec3(0.25, 0.125, 0.0625);
        // (a storm's a little sooner: three pixels across, all over so large a face, they are grain)
        float fine_px = R > 5000.0 ? 1.7 : 1.0;
        vec3 wa = smoothstep(vec3(1.5 * fine_px), vec3(4.0 * fine_px), cs / px) * (R > 5000.0 ? vec3(1.25, 0.9, 0.5) : vec3(1.0));
        vec3 ra = 1.0 - (1.0 - da.rgb) * (1.0 - da.rgb);
        float disp = dot((ra - 0.62) * cs, wa) * 0.42;
        shred = da.a - 0.5;
        lobe = ra.r * 0.6 + ra.g * 0.4;
        float fw = smoothstep(1.5, 4.0, 0.16 * cs.x / px) * det;
        if (fw > 0.0) {
            vec4 db = td_detail_noise(p3 / (T1 * 0.16) + 0.37);
            vec3 rb = 1.0 - (1.0 - db.rgb) * (1.0 - db.rgb);
            disp += dot((rb - 0.62) * cs, smoothstep(vec3(1.5), vec3(4.0), 0.16 * cs / px)) * (0.16 * 0.5 * fw);
            shred = shred * 0.7 + (db.a - 0.5) * 0.45 * fw;
        }
        disp *= 1.0 - 0.6 * wisp;
        disp += shred * wisp * 0.22 * T1 * smoothstep(1.5, 4.0, cs.x / px);
        sd += disp * det;
        zb += (shred * 60.0) * det;
    }
#endif
    // (the base cut by the condensation level, a little frayed)
    sd = min(sd, zb);
    // from clear to dense: within some metres where a thermal pushes out, over many tens of metres where the
    // cloud is mixing away; never sharper than about a pixel, and for the light no sharper than its step
    float ramp = max(mix(16.0, 70.0, wisp * wisp), 1.1 * px);
    // (the droplets' water grows with the height above the base: a tower's crown is several times as dense)
    float dens = mix(1.0, mix(1.0, 2.0, smoothstep(200.0, 2000.0, z)), 1.0 - wisp) * mix(1.0, 0.45, wisp * wisp);
    float body = td_light_march ? td_saturate(sd / ramp + 0.35) : td_saturate(sd / ramp + 0.12);
    td_cloud_sd = max(sd + 0.12 * ramp, td_cap_g);
    // a cloud only a pixel or two across is drawn as its mean over the pixel
    float sub = td_light_march ? 0.0 : 1.0 - smoothstep(1.5, 5.0, R / px);
    if (sub > 0.0) body *= mix(1.0, min(1.0, 2.0 / (TD_CLOUD_EXTINCTION * R)), sub);
    // the light: how much of the sky is seen (the volume's own shading; a bulge's top more, a crease less), and
    // under the cloud how much of the ground below lies in its shadow
    // (more on a storm's great shaded side, which has nothing else to show its billows by)
    td_sky_vis = td_heap_v.x * (R > 5000.0 ? mix(0.35, 1.4, lobe) : mix(0.8, 1.12, lobe));
    float near_base = 1.0 - smoothstep(30.0, 170.0, z);
    td_base = vec2(mix(1.0, 0.45, near_base * smoothstep(0.0, 0.35, best.x / R)), near_base);
    td_over_m = td_heap_v.z;
    if (cap > body) { td_sky_vis = 1.0; td_base = vec2(1.0, 0.0); td_over_m = 0.0; }
    return max(body * dens, cap);
}

// The density o metres (y up) from the point of a view's sample in a heap or storm, out of that one's volume alone (td_own_set);
// q and z: the sample's td_heap_q and td_heap_z.
float td_own_cloud(vec3 o, vec2 q, float z, float detail) {
    vec2 l = td_own_p.xy + td_own_m * (o.xz - td_own_lean * o.y);
    float h = td_own_p.z + o.y / td_own_s.x, R = td_own_s.z, px = max(0.0019 * td_view_m + 0.3, td_pixel_m);
    td_cloud_sd = -td_own_s.y;
    if (max(abs(l.x), abs(l.y)) > 0.99 || h > 1.06) return 0.0;
    vec4 v = textureLod(uCloudHeapTex, vec3((td_own_tile + 0.5 * l) * 0.25, clamp((h + 0.04) / 1.10, 0.01, 0.99)), clamp(log2(px * 45.0 / R), 0.0, 3.0));
    float g = (v.r * 2.0 - 1.0) * td_own_s.y + td_own_s.w * smoothstep(0.62, 0.38, h) * smoothstep(0.85, 0.55, 1.08 * length(l));
    td_heap_v = vec3(v.g, v.b, v.a * 1.5 * R);
    td_heap_near = 1e4;
    td_cap_g = -1e4;
    return td_heap_body(vec3(g, h, R), q + o.xz, z + o.y, detail, px);
}

/*
    Heaped cloud at q (metres, moving with the clouds), z metres above the base: cumulus, congestus and
    cumulonimbus, each cloud on its own (td_cu_size): many small ones, fewer middling ones and, here and there,
    a few large ones, in clusters and with clear sky between (the local cover swings around the weather's
    cover over tens of kilometres, and org arranges it: td_organise).
      low: whether these may stand here at all; tuft: how much of the sky tufts of altocumulus (floccus, and
      castellanus where castl is high) fill at height zt over the middle layer's base, at qt (metres, moving with
      that layer): small heaps of the same kinds, a few hundred metres across.
    Leaves the cloud the point lies deepest in, or nearest to, in best, td_heap_v, td_heap_z and td_heap_near.
*/
// The sides of the grids the heaps stand on (metres), smallest first, a factor sqrt 8 apart, and how many of their cells hold
// one: of the small, the middling and the large.
const float TD_HEAP_SIDE[4] = float[4](1100.0, 3111.0, 8800.0, 24890.0);
const vec2 TD_HEAP_TURN[4] = vec2[4](vec2(1.0, 0.0), vec2(0.2963, 0.9551), vec2(-0.8244, 0.5660), vec2(-0.7849, -0.6197));   // (how each is turned)
const vec3 TD_HEAP_NUM = vec3(1.3, 3.0, 2.8);
// How far up that ladder the sizes go in the air as it is mixed now. Thermals stand some 1.5 to 3 times as far apart as the mixed
// layer is deep (Stull 1988), and the clouds they feed are as large as they: a base at 1100 m has cumulus some hundred metres
// wide, one at 4 km over a desert few and great ones. The grids stay (td_turn): with the depth one size goes and the next comes.
float td_heap_scale() { return uCloudMixedM > 0.0 ? log2(clamp(uCloudMixedM / 1100.0, 0.8, 3.6)) / 1.5 : 0.0; }
// How deep the heaps may grow at least (metres): what rises from so deep a layer overshoots into the stable air over it.
float td_heap_least() { return uCloudMixedM > 0.0 ? max(0.3 * min(uCloudMixedM, 4000.0), 150.0) : 150.0; }
// The height of their tops (block y).
float td_heap_top(vec4 w) { return max(td_cloud_top(w), uCloudBaseAltitudeY + td_heap_least() / td_mpb()); }
float td_heap_z = 0.0;           // height above its own base (metres)
vec2 td_heap_q = vec2(0.0);      // metres from its middle (td_heap_m)
void td_convective(vec2 q, float z, float depth, float cover, float tower, float storm,
                   vec4 org, vec2 low_dir, bool low, vec2 qt, float zt, float tuft, float castl, float px, inout vec3 best) {
    bool skip = td_skip && !td_light_march;
    if (skip && td_stride_cap > 1e4) {
        float at = min(low ? min(min(td_free[0], td_free[1]), min(td_free[2], td_free[3])) : 1e9, tuft > 0.0 ? min(td_free[4], td_free[5]) : 1e9);
        if (at > td_ray_m + 250.0) { td_heap_near = min(td_heap_near, at - td_ray_m); return; }
    }
    // (the ray through the field: the warp below bends it, so its direction there is told from where it last was)
    td_ray_q = td_ray_d;
    vec2 up = td_upper_dir();
    vec2 qs = q, nn = vec2(0.5), lean = vec2(0.0);
    float cl = 0.0, ck = 0.0;
    if (low) {
        lean = up * mix(0.04, 0.12, tower);
        qs = q - lean * z;
        nn = td_noise2x2(qs / 13000.0, 11);
        qs += (nn - 0.5) * 2400.0;
        float meso = nn.x * 0.6 + nn.y * 0.4;
        // (fair-weather cumulus over even ground fill the sky about evenly, tens of kilometres round: the
        // swing is milder where the cover is low, or whole regions some 10 km across stood empty)
        float swing = mix(0.55, 1.0, td_lstep(0.3, 0.5, cover)) * (1.0 - 0.65 * td_lstep(0.5, 1.0, cover)) * (1.0 - 0.7 * storm) * (1.0 - 0.6 * td_saturate(0.5 * org.z + org.w));
        cl = cover * (1.0 + swing * (smoothstep(0.15, 0.85, meso) * 2.0 - 1.0)) * org.x;
        // (how much they come in clumps, td_cu_size)
        ck = (1.0 - td_lstep(0.6, 1.0, cl)) * (1.0 - 0.7 * storm);
        if (skip) {
            float dr = td_ray_m - td_last_q.z;
            vec2 v = (qs - td_last_q.xy) / max(dr, 1.0);
            if (td_last_q.z >= 0.0 && dr > 2.0 && distance(v, td_ray_d.xz) < 0.5) td_ray_q.xz = v;
            td_last_q = vec3(qs, td_ray_m);
        }
    }
    {
        // (the base's wind about 1.4 times the wind near the ground, as for the middle layer's shear)
        vec2 shv = td_mid_wind() - 1.4 * uWindVector;
        float shl = length(shv);
        td_cu_shear = vec3(shl > 0.3 ? shv / shl : up, smoothstep(1.5, 8.0, shl));
    }
    bool heaps = td_has_heaps();
    float strength = td_saturate(cl * 1.2);
    // high cover: the clouds swell, so they merge (where the weather's cover is high, not where streets or
    // cells only gather it)
    float spread = 0.6 * smoothstep(0.4, 1.0, min(cl, cover * 1.15));
    // the large clouds come in some regions and not in others (and where open cells meet)
    float large = max(td_lstep(0.35, 0.75, nn.x), max(org.w, storm));
    vec2 sdir = mix(up, low_dir, smoothstep(0.0, 0.5, org.z));
    float sl = length(sdir);
    sdir = sl > 0.05 ? sdir / sl : low_dir;
    // how tall for their width: small clouds stay squat (humilis), middling ones grow about half as tall
    // as wide and more (mediocris), and where the air lets them tower the bigger ones grow as tall as wide
    // and taller (congestus); shallow air keeps them all squat
    float grow = sqrt(tower);
    float fk = smoothstep(0.15, 0.85, cl);
    float med = smoothstep(500.0, 1800.0, depth), medh = sqrt(med);
    // (the large ones follow the weather's cover, swung, but not where rows and rings only gather it:
    // there the walls are of middling clouds, the biggest where cells meet)
    float cw = cl / max(org.x, 1.0);
    float cap = td_cap_g, depth_hi = td_depth_hi;
    vec3 low_ray = td_ray_q;
    int seen = 0;
    // (only the sizes there can be: of the ladder's four three, or, while the air's depth lies between, all)
    float ladder = td_heap_scale();
    int lo = ladder > 0.8 ? 1 : 0, nh = cl > 0.0 ? (ladder < 0.3 ? 3 : 4) - lo : 0, m = nh + (tuft > 0.0 ? 2 : 0);
    for (int i = 0; i < 12; i++) {
        // (one call for all the sizes: compilers copy a function into every place that calls it. Along a ray first the
        // sizes that may begin here, then those that would hold up its next stride)
        if (i >= (skip ? 2 * m : m)) break;
        int k = i < m ? i : i - m;
        k += k < nh ? lo : 4 - nh;
        bool t = k >= 4, t2 = k == 5;
        // which size it is in air mixed as deep as here: 0 small, 1 middling, 2 large (td_heap_scale)
        float sz = float(k) - ladder;
        if ((!t && (sz < -0.8 || sz > 2.7)) || (seen >> k & 1) == 1) continue;
        if (skip && (i < m ? td_free[k] > td_ray_m : td_free[k] - td_ray_m > td_heap_near)) continue;
        seen |= 1 << k;
        float s1 = td_saturate(sz), s2 = td_saturate(sz - 1.0);
        td_ray_q = t ? td_ray_d : low_ray;
        td_depth_hi = t ? 0.0 : depth_hi;
        td_cu_lean = t ? vec2(0.0) : lean;
        float near0 = td_heap_near;
        td_heap_near = 1e4;
        td_heap_in = false;
        if (t) { td_cap_g = -1e4; cap = max(cap, td_cap_g); }
        float was = best.x, side = t ? (t2 ? 1900.0 : 640.0) : TD_HEAP_SIDE[k];
        // (the smallest, a few hundred metres wide, are left out where they are under some two pixels: a ray along the horizon
        // crossed hundreds of their cells)
        float far_a = 1.0 - smoothstep(75000.0, 100000.0, td_ray_m * 1100.0 / side);
        if (!t && k < 2 && far_a <= 0.0) { td_heap_near = near0; if (skip) td_free[k] = 1e9; continue; }
        // (their number falls about with the square of their width, so most of the cover is the middling and the large ones';
        // the large ones grow in some places and not in others)
        vec4 pf = t ? vec4(tuft, 2.2, t2 ? -0.35 : 0.0, 1.0)
                    : vec4(mix(cl, cw, s2), mix(mix(TD_HEAP_NUM.x, TD_HEAP_NUM.y, s1), TD_HEAP_NUM.z, s2), mix((0.04 + 0.4 * tower) * s1, -0.35 + 0.25 * storm + 0.5 * org.w, s2),
                           mix(1.0 - 0.5 * storm * (1.0 - s1), max(large, smoothstep(0.35, 0.8, cw)), s2) * smoothstep(-0.8, -0.15, sz) * smoothstep(2.7, 2.1, sz));
        td_cu_size(t ? qt : qs, t ? zt : z, side, t ? mat2(1.0) : mat2(TD_HEAP_TURN[k].x, TD_HEAP_TURN[k].y, -TD_HEAP_TURN[k].y, TD_HEAP_TURN[k].x), k + 1, pf,
                   t || sz > 1.5 ? vec3(0.0) : vec3(org.x, 0.45 * s1, 0.35 * (1.0 - s1)),
                   t ? (t2 ? vec2(0.1, 0.34) : vec2(0.1, 0.44)) : vec2(mix(mix(0.1, 0.15, s1), 0.18, s2), 0.42),
                   t ? vec3(mix(0.55, 0.7, castl), mix(0.9, 1.7, castl), mix(1.0, 1.4, castl))
                     : mix(mix(vec3(mix(0.55, 0.8, medh), mix(0.95, 1.3, medh), 1.0), vec3(mix(0.62, 0.95, medh), mix(1.05, 1.7, medh), mix(1.0, 1.5, grow)), s1),
                           vec3(mix(0.62, 1.0, med), mix(1.05, 1.8, med), mix(1.0, 1.6, grow)), s2),
                   t ? mix(320.0, 1100.0, castl) : depth, t ? 1.0 : strength, t ? 0.0 : storm, t ? 0.0 : spread, sdir, t ? 0.25 : mix(0.25, 0.12, s2),
                   t ? 1.0 : far_a * mix(1.0, mix(mix(1.3, 1.5, s1), 1.25, s2), fk), t ? 0.0 : mix(ck, 0.6 * ck, s1) * (1.0 - s2), px, heaps, best);
        if (skip) td_free[k] = td_heap_in ? -1.0 : td_ray_m + td_heap_near;
        td_heap_near = min(td_heap_near, near0);
        if (best.x > was) { td_heap_z = t ? zt : z; td_heap_q = td_heap_m; }
        if (t) td_cap_g = -1e4;
        cap = max(cap, td_cap_g);
    }
    td_cap_g = cap;
}

/*
    How much of the altocumulus at height hm stands as separate heaps, for td_convective: x how much of the sky they fill
    (0: none), y how much they grow into turrets (castellanus), 0..1. The rest is rafts of cells (td_mid_cloud).
*/
float td_tuft_share(vec4 w, vec4 l, out float castl) {
    vec4 air = td_air();
    // mid-level instability: from the air over the player, and where the cell's cumulus tower through the
    // middle levels
    float tower = smoothstep(0.3, 0.55, w.g) * (1.0 - smoothstep(0.6, 0.8, w.g));
    castl = max(smoothstep(4.0, 3.0, air.x) * smoothstep(0.55, 0.8, air.y), 0.8 * tower) * (1.0 - smoothstep(0.6, 0.92, l.g));
    return td_has_heaps() ? smoothstep(0.1, 0.5, castl) : 0.0;
}
// (z: metres to where the nearest could be, from outside their layer)
vec4 td_tufts(vec2 q, float hm, vec4 w, vec4 l) {
    float zt = hm - td_mid_base_m();
    if (l.g < 0.02) return vec4(0.0, 0.0, 1e4, 0.0);
    float castl, share = td_tuft_share(w, l, castl);
    if (share < 0.02) return vec4(0.0, 0.0, 1e4, 0.0);
    float top = mix(420.0, 1200.0, castl), out_m = max(-zt, zt - top);
    if (out_m > 0.0) {
        if (td_skip && !td_light_march) out_m = (zt < 0.0) == (td_ray_d.y > 0.0) ? out_m / max(abs(td_ray_d.y), 1e-3) : 1e4;
        return vec4(0.0, castl, out_m + 1.0, 0.0);
    }
    vec2 qm = q + (uCloudDriftXZ - uCloudDriftMidXZ) * td_mpb();
    float patch_k = td_noise2(qm / 21000.0, 13) * 0.4 + td_noise2(qm / 5200.0, 22) * 0.35 + td_noise2(qm / 1700.0, 23) * 0.25;
    float k = td_saturate(l.g * share * mix(0.0, 3.0, smoothstep(0.38, 0.68, patch_k)));
    // (turrets stand in lines on a common base)
    k *= mix(1.0, 1.5 * smoothstep(0.42, 0.62, td_noise2(td_turn(uCloudTurnMid, qm) / vec2(15000.0, 2700.0), 25)), 0.85 * castl);
    return vec4(k, castl, k > 0.0 ? 1e4 : 300.0, 0.0);
}

/*
    The low cloud and the towers at q (metres, moving with the clouds), height hm (metres above
    sea level), under grid cell w with layers l, read at world xz (blocks): heaped cloud
    (td_convective), stratocumulus as a layer of closed cells, stratus and nimbostratus as a sheet;
    arranged by the grid's organisation (td_organise); and, tufts, the heaps of the middle layer.
*/
float td_low_cloud(vec2 q, vec2 xz, float hm, vec4 w, vec4 l, float detail, bool tufts) {
    float cover = w.r;
    float base = td_base_m();
    float z = hm - base;
    float px = max(0.0019 * td_view_m + 0.3, td_pixel_m);
    // drizzle falls from a low stratus deck: where it drizzles under a sheet, the deck's underside is
    // a little darker (the drizzle reads as coming from it, not from a veil of middle cloud)
    // (the base stays where it is: the march and the rain shafts find the deck by td_base_m's plane)
    float drizzle = smoothstep(0.03, 0.1, w.b) * (1.0 - smoothstep(0.22, 0.32, w.b))
                  * smoothstep(0.6, 0.92, l.r) * (1.0 - smoothstep(0.25, 0.6, w.g));
    float span = td_tropo_m() - base;
    float depth = max(w.g * span, 150.0);
    // (the billows on the highest tops reach a little above the depth)
    // (a moist layer above towering cumulus: pileus caps over the rising towers, td_cu_size. The layer
    // must be within a few hundred metres' lift of saturation, about 90 % and more, or a middle layer
    // of some extent must stand there: at 72 % the air lifted over a tower stays clear)
    td_pileus_k = smoothstep(0.32, 0.42, w.g) * (1.0 - smoothstep(0.58, 0.66, w.g))
                * max(smoothstep(0.3, 0.6, l.g), smoothstep(0.88, 0.97, td_air().y));
    float capm = td_pileus_k > 0.0 ? 450.0 : 0.0;
    float form = l.r;
    float storm = smoothstep(0.5, 0.85, w.g);
    // vertical growth: congestus and cumulonimbus (not out of the rain sheet of a front, deep as it is)
    float tower = smoothstep(0.25, 0.6, w.g) * (1.0 - smoothstep(0.6, 0.9, form) * (1.0 - storm));
    float heaped = max(1.0 - smoothstep(0.2, 0.55, form), tower);
    float st = smoothstep(0.6, 0.92, form) * (1.0 - tower);   // a smooth sheet
    float sc = max(0.0, 1.0 - heaped - st);                   // a lumpy layer between
    // the cover is shared between the heaps and the layer, each at full density where it is: as
    // the form turns from heaps to a layer, the layer's cells come in among fewer heaps (broken
    // cloud), and neither fades into a veil over the whole sky
    float c_h = cover * heaped;
    float c_l = heaped < 0.999 ? td_saturate(1.0 - (1.0 - cover) / max(1.0 - c_h, 1e-3)) : 0.0;

    // streets, open cells, lee waves
    vec4 org = vec4(1.0, 1.0, 0.0, 0.0);
    td_row_o = vec2(0.0, 1.0);
    vec2 wind = uWindVector;
    bool low = cover >= 0.01 && z > 0.0 && z < max(max(depth, td_heap_least()) * 1.06 + 60.0 + capm, w.g > 0.2 ? 0.72 * span : 0.0);
    if (low) {
        vec4 o = td_anvils(xz);
        if (o.g + o.b + o.a > 0.01) {
            wind = td_wind(xz);
            org = td_organise(q, xz * td_mpb(), o, wind, depth, base);
        }
    }
    // upshear of a storm (the side the wind aloft comes from) stands its flanking line, towers a few
    // kilometres across stepping up to it, about 0.35 to 0.6 of its height from 14 km out in; the heaps close
    // round its core and in its lee stay low
    float cdepth = max(depth, td_heap_least());
    td_stride_cap = 1e5;
    td_depth_hi = 0.0;
    if (low && td_storm_r > 0.0) {
        vec2 so = (xz - td_storm_c) * td_mpb();
        float sl = max(length(so), 1.0), out_m = sl - td_storm_r;
        float upshear = smoothstep(0.1, 0.7, -dot(so / sl, td_upper_dir()));
        if (out_m < 18000.0) {
            // (strides of a few kilometres, for as deep as the clouds may be so far on)
            td_stride_cap = 2500.0;
            td_depth_hi = span * mix(0.3, 1.0, smoothstep(2000.0, 12000.0, out_m + td_stride_cap));
            if (out_m < 16500.0) td_depth_hi = max(td_depth_hi, span * mix(0.6, 0.33, smoothstep(2000.0, 11000.0, out_m - td_stride_cap)));
        }
        float fl = upshear * (1.0 - smoothstep(10000.0, 14000.0, out_m));
        cdepth = min(cdepth, span * mix(0.3, 1.0, smoothstep(2000.0, 12000.0, out_m)));
        if (fl > 0.0) {
            cdepth = mix(cdepth, max(cdepth, span * mix(0.6, 0.33, smoothstep(2000.0, 11000.0, out_m))), fl);
            org.w = max(org.w, 0.9 * fl);
        }
    }
    float ztop_h = cdepth * 1.06 + 60.0 + capm;
    vec3 best = vec3(-1e4, 0.0, 1000.0);
    td_cap_g = -1e4;
    td_heap_near = 1e4;
    td_heap_v = vec3(1.0, 0.5, 0.0);
    td_heap_z = z;
    td_heap_q = vec2(0.0);
    // (over the tops here nothing but the storm: down to them is the way to the nearest)
    bool heaps = low && heaped > 0.01 && z <= ztop_h && !td_storm_only && td_storm_b.x < 200.0;
    if (cover >= 0.01 && !heaps && z > ztop_h) {
        td_heap_near = max(z - ztop_h, 1.0);
        if (td_skip && !td_light_march) td_heap_near = td_ray_d.y < 0.0 ? td_heap_near / max(-td_ray_d.y, 1e-3) : 1e4;
    }
    // altocumulus floccus and castellanus: tufts and turrets, small heaps at the middle layer's height
    vec4 tf = tufts && !td_storm_only ? td_tufts(q, hm, w, l) : vec4(0.0, 0.0, 1e4, 0.0);
    if (heaps || tf.x > 0.0)
        td_convective(q, z, cdepth, c_h, tower, storm, org, td_dir_of(wind), heaps,
                      q + (uCloudDriftXZ - uCloudDriftMidXZ) * td_mpb(), hm - td_mid_base_m(), tf.x, tf.y, px, best);
    td_heap_near = min(min(td_heap_near, td_storm_near), tf.z);
    if (td_storm_b.x > best.x) { best = td_storm_b; td_heap_v = td_storm_v; td_heap_z = z; td_heap_q = (xz - td_storm_c) * td_mpb(); }
    float d = td_heap_body(best, td_heap_q, td_heap_z, detail, px);
    if (low && sc + st > 0.01 && c_l > 0.005) {
        // the layer: stratocumulus, a sheet of closed cells grown in the same model as the heaps (a moist layer cooled
        // from its top: uCloudCellsTex B, evened out so that the share of it above 1 - c is c), as many of them
        // as the cover asks for, thickest in their middles; stratus and nimbostratus, a sheet whose thickness
        // changes over kilometres. Both have a surface a ray can stride to, as the heaps have
        // (a layer is thinner than heaps in the same air: stratocumulus a few hundred metres, as the
        // weather reckons a layer's depth, deeper where it rains; the heaps among it rise above it,
        // and from below its gaps show at a slant, not only overhead)
        float ldepth = min(depth, 300.0 + 500.0 * cover + 3200.0 * w.b * cover);
        float lc = min(c_l * org.y, 1.0);
        // (over tens of kilometres the seams open and close, and the cover swings: here a solid deck with only
        // darker seams, there cells standing apart, or none)
        float open_m = smoothstep(0.25, 0.75, td_noise2(mat2(0.8, 0.6, -0.6, 0.8) * q / 17000.0, 23) * 0.7
                                            + td_noise2(mat2(0.28, -0.96, 0.96, 0.28) * q / 7000.0, 24) * 0.3);
        float lcm = td_saturate(lc + (0.5 - open_m) * 0.9 * min(lc, 1.0 - lc) + 0.04 * smoothstep(0.85, 1.0, lc));
        float v = 0.5, v2 = 0.5;
        if (sc > 0.01) {
            v = td_cells_tap(q, 23000.0, px).b;
            v2 = td_cells_tap(mat2(0.8, 0.6, -0.6, 0.8) * q, 17000.0, px).g;
        }
        float e = td_saturate((v - 1.0 + lcm) / max(0.9 * lcm, 0.05));        // 0 at a cell's rim .. 1 in its middle
        float swell = td_noise2(q / 3900.0, 27) * 0.6 + td_noise2(q / 1500.0, 28) * 0.4;
        float t_sc = ldepth * (0.12 + 1.05 * e * (0.55 + 0.45 * v2)) * mix(0.75, 1.15, swell);
        float t_st = ldepth * mix(0.7, 1.2, swell);
        float stk = st / (sc + st);
        float ztop = mix(t_sc, t_st, stk);
        // (its underside: lumpy under the cells, sagging in their middles; under a sheet gentle swells)
        float zbot = mix(75.0 * (1.0 - e) + 60.0 * (1.0 - v2), 45.0 * swell, stk);
        float rim = mix((v - 1.0 + lcm) * 900.0, 1e4, max(stk, smoothstep(0.93, 1.0, lcm)));
        float lsd = min(min(ztop - z, z - zbot) * mix(0.75, 1.0, stk), rim);
        if (lsd < -60.0) {
            if (d <= 0.0) td_cloud_sd = max(td_cloud_sd, lsd + 40.0);
        } else {
            float ragged = 0.0;
#if !defined TD_SMALL_MAP
            if (detail > 0.0) {
                vec3 p3 = vec3(q.x, z, q.y);
                vec4 dt = stk < 0.95 ? td_detail_noise(p3 / 900.0) : vec4(0.6);
                if (stk > 0.05) dt.a = td_detail_noise(p3 / 2600.0).a;
                float fine_k = smoothstep(4.0, 1.5, px / 30.0);
                vec4 df = fine_k > 0.0 ? td_detail_noise(p3 / 170.0 + 0.31) : vec4(0.5);
                ragged = mix((dt.r * 0.5 + dt.g * 0.3 + dt.b * 0.2 - 0.62) * 110.0 + (df.r - 0.6) * 22.0 * fine_k, (dt.a - 0.5) * 60.0, stk);
            }
#endif
            lsd += ragged * detail;
            float ramp = max(mix(35.0, 90.0, stk), 1.2 * px);
            float layer = td_saturate(lsd / ramp + (td_light_march ? 0.35 : 0.1));
            // (a heap in a deck is the deck's: lit from above through it, not a dark ball in it)
            if (layer > d || layer > 0.6 || (layer <= 0.0 && d <= 0.0 && lsd > td_cloud_sd)) {
                td_cloud_sd = lsd + 0.1 * ramp;
                td_cloud_r = 2000.0;
                td_cloud_x = lsd / 2000.0;
                td_over_m = max(ztop - z, 0.0);
                td_deck_k = 1.0;
                // (the sky's light, the sun's diffused with it, comes down through what lies above: thick
                // cells dark, thin seams light)
                td_sky_vis = 1.0 / (1.0 + 0.1125 * TD_CLOUD_EXTINCTION * mix(1.5, 1.0, stk) * td_over_m);
                td_base = vec2(1.0, 1.0 - smoothstep(20.0, 160.0, z - zbot));
                td_inscatter = 1.0 - 0.25 * drizzle;
            }
            d = max(d, layer);
        }
    }
    return d;
}

/*
    Wave clouds (altocumulus lenticularis) at qg (world metres), z metres over the middle layer's base: where the
    airstream rises over the crest of a wave a moist layer of it condenses, and dries again on the way down, so the
    cloud stands still, a smooth saucer: arched top, flatter underside, sharp rim, wider across the wind than along
    it and bowed downwind at its ends. Moist and drier layers lifted alike give a pile of them (pile d'assiettes), each
    a little smaller than the one below. A lattice of them, some here and there, more the higher lens; the least of
    the ways to one's surface (metres, positive inside, -1e4 with none near); over: metres of it overhead.
*/
float td_lens(vec2 qg, float z, float lens, float px, out float over) {
    over = 0.0;
    if (z < -1500.0 || z > 5000.0) return -1e4;
    const float S = 17000.0;
    vec2 wd = td_upper_dir(), g = qg / S, c0 = floor(g), f = g - c0;
    vec2 off = vec2(f.x >= 0.5 ? 1.0 : -1.0, f.y >= 0.5 ? 1.0 : -1.0);
    vec2 m2 = 0.25 + abs(f - 0.5);
    float sd = -S * min(m2.x, m2.y);
    for (int k = 0; k < 4; k++) {
        vec2 c = c0 + vec2(float(k & 1), float(k >> 1)) * off;
        vec4 h = td_hash4(vec3(c, 91.0));
        float there = lens * 1.2 - h.z;
        if (there <= 0.0) continue;
        vec2 d = (g - c - 0.3 - 0.4 * h.xy) * S;
        float B = mix(3200.0, 7600.0, h.w) * (0.6 + 0.4 * td_saturate(4.0 * there)), A = B * mix(0.42, 0.7, fract(h.w * 17.3));
        vec2 r = vec2(dot(d, wd), dot(d, vec2(-wd.y, wd.x)));
        r.x -= 0.35 * r.y * r.y / B;
        float H = 0.075 * B + 80.0;
        int np = 1 + int(2.99 * fract(h.x * 31.7 + h.y));
        for (int j = 0; j < np; j++) {
            float fj = float(j), sc = 1.0 - 0.17 * fj;
            vec2 e = vec2(r.x - 0.1 * A * fj, r.y) / (vec2(A, B) * sc);
            float rr = length(e), zz = z - 700.0 - 900.0 * fract(h.y * 13.1) - fj * H * 0.8;
            float q2 = 1.0 - rr * rr;
            // (the rim tapers to an edge; faint steps in it where the layers of the air differ)
            float lam = 1.0 + 0.015 * sin(rr * 26.0 + h.x * 40.0) * smoothstep(0.4, 0.9, rr);
            float top = H * q2 * lam, bot = -0.28 * H * q2;
            float s1 = rr < 1.0 ? min(top - zz, zz - bot) * 0.8 : -max((rr - 1.0) * A * sc * 0.9, max(abs(zz) - 0.3 * H, 0.0));
            if (s1 > 0.0) over = max(over, top - zz);
            // (joined smoothly, a notch between one and the next)
            float jk = j > 0 ? td_saturate(0.5 + 0.5 * (s1 - sd) / (0.18 * H)) : float(s1 > sd);
            sd = mix(sd, s1, jk) + (j > 0 ? 0.18 * H * jk * (1.0 - jk) : 0.0);
        }
    }
    return sd;
}

/*
    Cloud and precipitation density at world position p (blocks): x cloud (0..1), y rain or
    snow (0..1). The low cloud, storm towers, their anvils and shelf clouds, and the rain shafts
    (the middle and high layers are drawn on their own, td_mid_cloud and td_high_cloud).

    deep_only 1: only deep cloud (towering storms, their anvils and shelf clouds) and the rain
    shafts, for packs that draw ordinary cumulus themselves; 0: every cloud from the base up.
    detail 0 is cheaper (shadows, far away). w and l return the grid's cell.
*/

vec3 td_grid_p = vec3(1e9);
vec2 td_grid_off = vec2(0.0);
vec4 td_grid_w = vec4(0.0), td_grid_l = vec4(0.0);
vec2 td_density_cell(vec3 p, float deep_only, float detail, out vec4 w, out vec4 l) {
    td_inscatter = 1.0;
    td_sky_vis = 1.0;
    td_base = vec2(1.0, 0.0);
    td_cloud_x = -1.0;
    td_cloud_sd = -1e4;
    td_heap_on = false;
    td_layered = false;
    td_over_m = 0.0;
    td_deck_k = 0.0;
    w = vec4(0.0);
    l = vec4(0.5, 0.0, 0.0, 0.0);
    if (!td_active()) return vec2(0.0);
    float mpb = td_mpb();
    float hm = td_alt(p.y);
    // the grid's cells are read a little off the point, by a smooth offset that changes with
    // height: cloud fields get ragged, lobed edges and walls that bulge and lean instead of
    // following the cells' outlines straight up
    // (a 2D noise sliding sideways with height: the walls lean one way, then another)
    // (slowly with height above the base: some kilometres over a storm's trunk, a few hundred metres
    // over a heap; turning over 3.4 km there, the cover a heap read swung at one height and came back
    // above, so where the cover or tops changed across the field it pinched the heap into a stack of
    // balls, a snowman, or cut it in two; clouds-v4)
    vec2 qw = (p.xz - uCloudDriftXZ) * mpb / 5200.0 + vec2(0.37, -0.61) * (min(hm, td_base_m()) / 3400.0 + max(hm - td_base_m(), 0.0) / 12000.0);
    // (and it changes over kilometres: a ray's samples a few tens of metres apart share one reading)
    if (!td_skip || distance(p, td_grid_p) * mpb > 60.0) {
        td_grid_off = (td_noise2x2(qw, 9) - 0.5) * (2600.0 / mpb);
        td_grid_w = td_sample(p.xz + td_grid_off);
        td_grid_l = td_layers(p.xz + td_grid_off);
        td_grid_p = p;
    }
    vec2 xzw = p.xz + td_grid_off;
    w = td_grid_w;
    l = td_grid_l;
    float base = td_base_m();
    float span = max(td_tropo_m() - base, 1.0);
    float z = hm - base;                        // metres above the cloud base
    vec2 q = (p.xz - uCloudDriftXZ) * mpb;      // metres, moving with the clouds
    vec2 upper = td_upper_dir();
    float cloud = 0.0, rain = 0.0;

    // the low cloud and the towers (only the towers for packs with their own cumulus)
    float keep = mix(1.0, smoothstep(0.35, 0.55, w.g), deep_only);
    // (below the base, how far below it: the base is a plane, which the march finds by this)
    td_heap_on = true;
    if (z <= 0.0) td_cloud_sd = z - 1.0;
    float px = max(0.0019 * td_view_m + 0.3, td_pixel_m);
    td_find_storm(p.xz);
    if (z > -50.0) td_storm_volume(xzw, z, span, px);
    if (z > 0.0) cloud = td_low_cloud(q, xzw, hm, w, l, detail, deep_only < 0.5) * keep;
    // (a pack that draws the ordinary clouds itself: the storms' distances do not tell of all that stands here)
    if (deep_only > 0.5) td_layered = true;

    // the anvil (incus): spread downwind from a storm's top (worked out over the whole grid) and
    // flattened under the tropopause, thick where it grows out of the storm's trunk and thinning
    // downwind, a wedge, into translucent, fibrous ice (cirrus spissatus) streaked along the wind;
    // pouches (mammatus) hang from its underside near the storm, and an overshooting dome punches
    // above the deck over an updraught in the core
    // (nothing to add where the storm's body is dense already)
    float a0 = z > 0.0 && cloud < 0.5 ? td_anvils(p.xz).r : 0.0;
    vec2 axz = p.xz;
    if (z > 0.5 * span && cloud < 0.5 && (a0 > 0.0 || td_storm_r > 0.0)) {
        // (its rim frayed and lobed over some kilometres, not the field's smooth outline)
        axz += (td_noise2x2(q / 9000.0, 51) - 0.5) * (6000.0 / mpb) + (td_noise2x2(q / 2300.0, 52) - 0.5) * (1700.0 / mpb);
        a0 = td_anvils(axz).r;
    }
    if (a0 > 0.01 && z <= 0.5 * span) td_cloud_sd = max(td_cloud_sd, min(z - 0.56 * span, -20.0));
    if (z > 0.5 * span && z < span + 2200.0 && cloud < 0.5) {
        float a = a0;
        // (the storm's own volume holds the near part of its anvil: this one carries on downwind of it)
        if (td_storm_r > 0.0) a *= smoothstep(-0.05, 0.5, dot(p.xz - td_storm_c, upper) * mpb / td_storm_reach);
        // (its upwind edge: the top runs on a kilometre or two further upwind than the underside, a
        // back-sheared lip thinning out (thin and short: half as dense over 1.5 km, where a denser lip
        // 2.5 km out stood over the tower as a white hood; clouds-v4), not a wall: the field's sharp
        // upwind edge, the same at every height, stood up as a cliff kilometres high)
        if (a < 0.5 && z > span - 1200.0 && td_storm_r <= 0.0)
            a = max(a, 0.5 * td_anvils(axz + upper * (1500.0 / mpb)).r * smoothstep(span - 1000.0, span - 300.0, z));
        float core = smoothstep(0.55, 0.85, w.g) * w.r;
        if (a > 0.01) {
            vec2 r = td_turn(uCloudTurnLow, q);
            vec4 f1 = td_shape(vec3(r.x / 70000.0, z / 5000.0, r.y / 3800.0));
            vec4 f2 = td_detail_noise(vec3(r.x / 30000.0, z / 1700.0, r.y / 1400.0) + 0.31);
            float fib = f1.r * 0.6 + f2.a * 0.4;
            // (thick where it grows out of the storm, thinning downwind as its cover falls off: a
            // wedge, at half its length less than half as thick, not a slab of one thickness)
            float aw = smoothstep(0.3, 1.0, a * mix(0.8, 1.15, fib));
            float thick = mix(250.0, 0.42 * span, aw * sqrt(aw)) * (0.8 + 0.4 * f1.g);
            // (over the storm's trunk it reaches down to meet it: the tower spreads into it)
            // (the far page's coarser grid blurs the core's peak: a lower threshold there too, so
            // a far storm's anvil still meets its trunk and no lid of underside shows between)
            thick = max(thick, 0.36 * span * max(core, smoothstep(0.45, 0.8, w.g) * w.r * float(td_view_m > 20000.0)));
            float v = (span - z) / max(thick, 1.0);           // 0 at the top, 1 at the underside
            // (its fibres streak the deck, less so its underside: a smooth grey floor darker for
            // the ice above it, not striped by the fibres' noise)
            float under = smoothstep(0.6, 0.8, v);
            float aa = a * mix(0.5 + 1.0 * fib, 0.8 + 0.4 * fib, under);
            // (where mammatus hang, the underside they hang from is smooth: the sinking, ice-laden air
            // there is a layer of its own, not the frayed fibres; clouds-v4)
            float mam_k = smoothstep(0.22, 0.42, a) * (1.0 - smoothstep(0.1, 0.5, core));
            float profile = smoothstep(-0.12, 0.04, v) * (1.0 - smoothstep(0.72, 1.0 + 0.2 * (f2.a - 0.5) * (1.0 - mam_k), v));
            float dens = smoothstep(0.03, 0.5, aa) * profile;
#if !defined TD_SMALL_MAP
            if (detail > 0.0 && dens > 0.0) {
                vec4 dt = td_detail_noise(vec3(r.x / 14000.0, z / 1500.0, r.y / 1100.0) + f1.gba * 0.2);
                float fbm = dt.r * 0.4 + dt.g * 0.3 + dt.a * 0.3;
                dens = td_saturate(td_remap(dens, (1.0 - fbm) * 0.55 * detail * (1.0 - 0.85 * mam_k * under), 1.0, 0.0, 1.0));
            }
#endif
            // ice: thin and translucent at the fringes, opaque only where it is thick
            dens *= mix(0.22, 0.85, smoothstep(0.15, 0.85, aa));
            // (it spreads downwind of the storm, hardly upwind: where a storm stands downwind and
            // none here or upwind, ahead of the trunk, it ends a little way out from its wall; the
            // anvils' field, on the coarse far page above all, spreads both ways)
            // (not cut off in a wall: its top reaches further upwind than its underside (the upwind
            // overhang, an anvil's back-sheared edge, thinning out), its edge frayed by the fibres)
            if (dens > 0.0 && w.g < 0.62) {
                float ahead = max(td_sample(p.xz + upper * (4000.0 / mpb)).g, td_sample(p.xz + upper * (10000.0 / mpb)).g);
                float behind = max(td_sample(p.xz - upper * (4000.0 / mpb)).g, td_sample(p.xz - upper * (12000.0 / mpb)).g);
                float cut = smoothstep(0.4, 0.7, ahead + 0.12 * (fib - 0.5)) * (1.0 - smoothstep(0.45, 0.62, max(behind, w.g + 0.08)));
                dens *= 1.0 - cut * mix(0.6, 1.0, smoothstep(0.15, 0.6, v));
            }
            // mammatus: rounded pouches hanging from the underside where the anvil is thick, some way
            // out from the core (where ice-laden air sinks from its base, cooled as the ice
            // sublimates; Schultz et al. 2006): lobes 1.2 to 1.7 km across and some hundreds of metres
            // deep, packed in a cellular array, smooth, most striking lit from below by a low sun
            float pouches = 0.0, pouch_sd = -1e5, bulge = 1.0;
            // (measured from an underside that does not change with height, the deck's mean one, and
            // cells of one size at every height: noise of height in either shears the pouches into
            // zigzags)
            float aw0 = smoothstep(0.3, 1.0, a);
            float below = (span - 0.92 * mix(250.0, 0.42 * span, aw0 * sqrt(aw0))) - z;
            if (mam_k > 0.01 && below > -200.0 && below < 900.0) {
                // (lobes 1.2 to 1.7 km across and 300 to 650 m deep: Schultz et al. 2006 give 1 to 3 km
                // and about 0.5 km)
                // (packed with no flat deck between, rounded and of all sizes: the cells of the overturning layer
                // (td_cells_tap), upside down. Their depth changes smoothly over the deck. The light sees an even
                // underside: thinner creases let it through as a net of bright lines)
                float hang = mix(300.0, 680.0, td_noise2(r / 6000.0, 42)) * mam_k;
                float mv = td_cells_tap(r, 44000.0, max(px, 330.0)).g;
                bulge = sqrt(td_saturate((mv - 0.08) / 0.92));
                float inside = hang * (td_light_march ? 0.55 : bulge) - below;
                float there = 1.0;
                // (a lobe of cloud as dense as the underside it hangs from, its surface smooth and sharp
                // within some tens of metres (the pouches' edges are a sharp boundary of the sinking,
                // particle-laden air: Schultz et al. 2006), and joined smoothly to the underside: a
                // thinner pouch read as a dark hole punched in the deck, and its soft rim as specks)
                pouches = smoothstep(-30.0, 160.0, inside) * there;
                pouches *= 0.85 * mam_k;
                pouch_sd = 0.7 * (inside + 30.0);
            } else if (mam_k > 0.01 && below >= 900.0) {
                pouch_sd = 640.0 - below;
            }
            // (how far inside its surface, for the march: the least of the ways to its top, to its underside and,
            // by how its cover falls off, to its rim; on the side its density says)
            float over = max(span - z, 0.0);
            float asd = min(min((v + 0.1) * thick, (0.93 - v) * thick), (aa - 0.03) * (aa > 0.03 ? 6000.0 : 16000.0));
            float ad = max(dens, pouches);
            // (where its ice is too thin to draw: on in strides of a few hundred metres, its edges are soft)
            if (ad <= 1.5e-3) ad = 0.0;
            asd = ad > 1.5e-3 ? max(asd, 2.0) : min(asd, -max(150.0, 6.0 * px) * td_low_steps);
            asd = pouches > 1.5e-3 ? max(asd, pouch_sd) : max(asd, min(pouch_sd, -max(40.0, 1.5 * px)));
            if (ad > cloud) {
                td_cloud_sd = asd;
                td_cloud_r = 3000.0;
                td_deck_k = 1.0;
                td_over_m = 0.6 * over * ad;
                td_sky_vis = 1.0 / (1.0 + 0.1125 * TD_CLOUD_EXTINCTION * td_over_m);
                td_inscatter = 1.0 - 0.35 * under * smoothstep(400.0, 2500.0, v * thick);
                if (pouches > 1.5e-3) {
                    // (a crease sees little but the pouches beside it)
                    float crease = mix(0.5, 1.0, smoothstep(0.15, 0.85, bulge));
                    td_sky_vis *= crease;
                    td_inscatter *= crease;
                }
                // (its underside and the pouches face the ground, which lights them at any height)
                td_base = vec2(1.0, max(under, step(1.5e-3, pouches)));
            } else if (cloud <= 0.0) {
                td_cloud_sd = max(td_cloud_sd, asd);
            }
            cloud = max(cloud, ad);
        }
    }

    // wave clouds: smooth lenses standing over the ground while the wind blows through them
    if (deep_only < 0.5 && l.a > 0.01) {
        float over;
        float lsd = td_lens(p.xz * mpb, hm - td_mid_base_m(), l.a, px, over);
        if (lsd > -9e3) {
            float ramp = max(30.0, 1.2 * px);
            // (its layers differ a little in their water: fine, level bands)
            float ld = td_saturate(lsd / ramp + (td_light_march ? 0.35 : 0.05)) * mix(0.2, 0.38, td_noise2(vec2(hm / 55.0, dot(p.xz, vec2(1.0)) * mpb / 9000.0), 53));
            if (ld > cloud) {
                td_cloud_sd = lsd + 0.05 * ramp;
                td_cloud_r = 3000.0;
                td_deck_k = 1.0;
                td_over_m = over;
                td_sky_vis = 1.0 / (1.0 + 0.08 * TD_CLOUD_EXTINCTION * over);
                td_inscatter = 1.0;
                td_base = vec2(1.0, 0.0);
            } else if (cloud <= 0.0) {
                td_cloud_sd = max(td_cloud_sd, lsd);
            }
            cloud = max(cloud, ld);
        }
    }

    // the shelf cloud: tiers hanging below the base along the gust front ahead of a storm's rain
    if (z < 0.04 * span && z > -900.0) {
        vec4 core = td_sample(p.xz - td_wind_dir() * (2600.0 / mpb));
        float s = smoothstep(0.4, 0.75, core.g) * smoothstep(0.25, 0.65, core.b) * (1.0 - 0.75 * w.b);
        if (s > 0.01) {
            float n = td_shape(vec3(q / 7000.0, 0.37).xzy).r;
            float bottom = -700.0 * s * (0.6 + 0.4 * n);
            float d = smoothstep(bottom, bottom + 220.0, z) * (1.0 - smoothstep(-50.0, 140.0, z));
            float tiers = 0.65 + 0.35 * sin(z * 0.032 + n * 7.0);  // the shelf's layered look
            float sd = s * d * tiers;
            float ssd = min(min(z - bottom, 140.0 - z), (s - 0.01) * 3000.0);
            if (sd <= 1.5e-3) sd = 0.0;
            ssd = sd > 1.5e-3 ? max(ssd, 2.0) : min(ssd, -20.0);
            if (sd > cloud) {
                td_cloud_sd = ssd;
                td_cloud_r = 3000.0;
                td_deck_k = 1.0;
                td_over_m = 700.0;
                td_sky_vis = 1.0 / (1.0 + 0.1125 * TD_CLOUD_EXTINCTION * 700.0);
                td_base = vec2(1.0, 1.0);
            } else if (cloud <= 0.0) {
                td_cloud_sd = max(td_cloud_sd, ssd);
            }
            cloud = max(cloud, sd);
        }
    }

    // rain shafts below the base, slanted by the wind; light rain evaporates on the way (virga);
    // ragged scud (fractus) hangs under the base of a raining sheet
    if (z < 0.0 && w.b > 0.01) {
        float below = -z;                                           // metres under the base
        float height = max(base - td_alt(uSeaLevelY), 300.0);
        float reach = mix(0.35, 1.25, smoothstep(0.05, 0.45, w.b)) * height;
        float fall = 1.0 - smoothstep(0.55 * reach, reach, below);
        vec2 sq = q + td_wind_dir() * below * 0.3;
        vec4 n4 = td_shape(vec3(sq.x / 3200.0, hm / 28000.0, sq.y / 3200.0));
        float n = n4.r * 0.75 + n4.a * 0.25;
        float shafts = smoothstep(0.7 - 0.45 * w.b, 1.0 - 0.3 * w.b, n + 0.3 * w.b);
        // (curtains streaked downwards: the falling rain in streaks some hundreds of metres wide
        // and kilometres tall, gaps between them; the heaviest at the core)
        float streak = td_detail_noise(vec3(sq.x / 2400.0, hm / 40000.0, sq.y / 2400.0) + 0.41).g;
        rain = w.b * fall * mix(0.15, 1.0, shafts) * mix(0.35, 1.6, smoothstep(0.25, 0.8, streak));
        rain *= 1.0 - smoothstep(8000.0, 15000.0, td_ray_m);
        if (cloud <= 0.0) td_over_m = max(td_over_m, 700.0 * w.r * (1.0 - smoothstep(0.0, 1200.0, below)));
        if (deep_only < 0.5 && below < 350.0 && l.r > 0.6) {
            vec4 sn = td_detail_noise(vec3(sq.x, hm * 1.6, sq.y) / 900.0);
            float sg = n4.g + 0.45 * (sn.r - 0.5) + 0.25 * (sn.a - 0.5);
            float scud = smoothstep(0.60, 0.95, sg) * (1.0 - smoothstep(120.0, 350.0, below)) * smoothstep(0.0, 60.0, below) * w.b * 0.6;
            float csd = min(min((sg - 0.60) * 500.0, 350.0 - below), below + 1.0);
            if (scud <= 1.5e-3) scud = 0.0;
            csd = scud > 1.5e-3 ? max(csd, 2.0) : min(csd, -15.0);
            if (scud > cloud) {
                td_cloud_sd = csd;
                td_cloud_r = 400.0;
                td_deck_k = 1.0;
                // (under the whole deck: no lighter than its underside)
                td_over_m = 300.0 + (500.0 + 3200.0 * w.b) * w.r;
                td_sky_vis = 0.95 / (1.0 + 0.1125 * TD_CLOUD_EXTINCTION * td_over_m);
                td_base = vec2(1.0, 1.0);
            }
            else if (cloud <= 0.0) td_cloud_sd = max(td_cloud_sd, csd);
            cloud = max(cloud, scud);
        }
    }
    return vec2(cloud, rain);
}

#if !defined TD_NO_CLOUD_SHADOW
vec2 td_density(vec3 p, float deep_only, float detail) {
    vec4 w, l;
    return td_density_cell(p, deep_only, detail, w, l);
}
#endif

// Set by td_mid_cloud for the light: the extinction per metre of its density (an altocumulus' small
// droplets are dense, an altostratus' ice thin), the share of ice (the phase), and how much light
// the sample scatters onward (as td_inscatter).
float td_mid_k = 0.022;
float td_mid_ice = 0.0;
float td_mid_lit = 1.0;
float td_mid_sheet = 0.0;    // (and how much of it is a sheet, altostratus)
// How far below the middle layer its fall streaks (virga) reach, metres.
const float TD_MID_VIRGA = 1500.0;

/*
    The middle cloud at q (metres, moving with the layer) and height hm, under grid cell w with
    layers l: altocumulus, altostratus, wave clouds, and what the air above the player makes of them
    (td_air; the low wind, the middle layer's and the one aloft give the shear):
      altocumulus: rounded elements in patches, lined up in rolls across the shear where it is
        strong (undulatus);
      altostratus where the cover is thick or steady rain falls (the shield of a front): a grey
        sheet of ice crystals, translucent (the sun shows as through ground glass) unless it is deep
        over rain;
      castellanus: turrets rising from the elements where the middle troposphere is conditionally
        unstable (its stability under a moist adiabat's, about 3.5 K/km in d(theta)/dz, in moist air)
        or where towering cumulus in the cell show it is;
      fall streaks (virga): where the layer is colder than about -10 degC its elements glaciate
        (Wegener-Bergeron-Findeisen) and their ice falls, sublimating in the drier air below
        within a kilometre or so; it falls into slower air, so the streaks trail behind the
        elements and hook (their lag grows with the square of the fall);
      Kelvin-Helmholtz billows on the layer's top where the shear is strong for the stability
        (bulk Richardson number of the 850-500 hPa layer under about 2): breaking waves in a row
        across the shear, a few kilometres apart;
      the smooth, stacked lenses of wave clouds, which stand over the ground (qs: world metres)
        while the wind blows through them.
*/
// (true for the light's samples: the sheet's striated underside left out)
bool td_mid_coarse = false;

// The share of the sky an altocumulus' elements fill at q: rafts of them some tens of kilometres across with thin places and
// loose ends; within a raft close to each other, with narrow gaps (perlucidus), or, floc, tufts standing apart (floccus).
// (x the share of the sky that its elements fill, y how much they are tufts, z how far in from the raft's edge, 0..1: in its middle
// they stand close or grow together, towards its edge they are apart and thin away; w how closed a grey sheet is there, 0 in
// its openings)
vec4 td_ac_raft(vec2 q, float cover, float floc) {
    // (three sizes, each bending the next: left straight, the noise's rows of cells made straight edges kilometres long.
    // MiddleRafts has the same sums for the map: change both)
    float a = td_noise2(mat2(0.6, -0.8, 0.8, 0.6) * q / 21000.0, 13), b = td_noise2(mat2(0.96, 0.28, -0.28, 0.96) * q / 7300.0 + vec2(1.6, -1.1) * a, 22);
    float r = a * 0.5 + b * 0.33 + td_noise2(mat2(0.28, -0.96, 0.96, 0.28) * q / 2300.0 + vec2(-1.3, 2.4) * b, 23) * 0.17;
    // (thresholds from the distribution of r, so that seen straight up they cover the share of the sky the weather asks for:
    // the rafts, whose gaps count as sky, up to some 60 %, the sheet above; under some 5 %, none: a few scraps are no cloud)
    float c = min(cover, 0.62), open = 0.805 - 0.52 * cover;
    float from = mix(0.6 + c * (-1.474 + c * (2.906 - 2.533 * c)), open + 0.02, smoothstep(0.6, 0.92, cover)) + 0.3 * smoothstep(0.08, 0.03, cover);
    float s = smoothstep(0.0, 1.0, (r - from) / 0.26);
    floc *= 1.0 - 0.8 * smoothstep(0.45, 1.0, s);
    return vec4(s * mix(0.94, 0.72, floc), floc, s, max(smoothstep(open - 0.05, open + 0.05, r), smoothstep(0.93, 0.99, cover)));
}
float td_ac_floc(vec2 q, float cover) {
    return smoothstep(0.44, 0.3, cover + 0.2 * (td_noise2(q / 30000.0, 24) - 0.5));
}

// (both, x and y, and z how deep the elements are there, metres; they change over kilometres: reckoned again every 250 m)
vec3 td_ac_v = vec3(0.0);
float td_ac_in = 0.0, td_ac_closed = 1.0;   // (td_ac_raft's z and w)
vec2 td_ac_q = vec2(1e9), td_ac_w = vec2(0.0);
void td_ac_at(vec2 q, float cover, float part) {
    if (dot(q - td_ac_q, q - td_ac_q) < 62500.0) return;
    td_ac_q = q;
    vec4 a = td_ac_raft(q, cover, td_ac_floc(q, cover));
    td_ac_v = vec3(a.x * part, a.y, mix(110.0, 230.0, td_noise2(q / 1000.0, 26)) * mix(1.0, 0.75, a.y) * mix(0.6, 1.0, a.z));
    td_ac_in = a.z;
    td_ac_closed = a.w;
}

// The cells there, the share of the elements' way in from their rims: 0 at a rim or outside, 1 in the middle; und: how much
// they are rolls across the shear. The picture is read at q + td_ac_w, which squeezes it here and draws it out there: elements
// two to three times as large as others.
float td_ac_cell(vec2 q, float und) {
    // (how wide the picture is laid: close cells some 500 m from one to the next, tufts apart from each other 210. The model's
    // cells have steep rims; read a step and a half coarser they thin out as the photographs')
    const float cell_m = 16000.0, tuft_m = 11500.0;
    float px = max(td_px_rad * td_view_m, td_pixel_m), lo = 2.6 / 384.0, v = 0.0;
    q += td_ac_w;
    if (und < 1.0) {
        if (td_ac_v.y < 1.0) v = td_cells_tap(q, cell_m, clamp(px, lo * cell_m, 2.0 * lo * cell_m)).r;
        if (td_ac_v.y > 0.0) v = mix(v, td_cells_tap(q, tuft_m, clamp(px, lo * tuft_m, 2.0 * lo * tuft_m)).g, td_ac_v.y);
    }
    if (und > 0.0) v = mix(v, td_cells_tap(td_turn(uCloudTurnMidShear, q) / vec2(2.2, 1.0), cell_m, clamp(px, lo * cell_m, 2.0 * lo * cell_m)).a, und);
    return td_saturate((v - 1.0 + td_ac_v.x) / max(td_ac_v.x, 0.3));
}
// For the light in them: the direction of the light, and the optical depth towards it that td_mid_cloud found (-1: none).
vec3 td_mid_sun = vec3(0.0, 1.0, 0.0);
float td_mid_od = -1.0;
float td_mid_from = 0.0;            // (seen from: -1 below, 1 above)
// (the fall streaks' ice: sublimating as it falls, half of it gone after 360 m)
const float TD_VIRGA_M = 520.0;
float td_virga_fall(float D) { return exp(-D / TD_VIRGA_M) * (1.0 - smoothstep(0.6, 1.0, D / TD_MID_VIRGA)); }
vec2 td_mid_dq = vec2(0.0);         // (how far on, metres, the next sample of a fall streak lies, and how far up)
float td_mid_dv = 0.0;
float td_mid_dz = 0.0;              // (how deep a slice of the layer the sample stands for, metres; 0: a point)

float td_mid_cloud(vec2 q, vec2 qs, float hm, vec4 w, vec4 l, float detail) {
    float z = hm - td_mid_base_m();
    td_mid_k = TD_MID_EXTINCTION;
    td_mid_ice = 0.0;
    td_mid_lit = 1.0;
    td_mid_sheet = 0.0;
    td_mid_od = -1.0;
    if (z < -TD_MID_VIRGA || z > TD_MID_THICK) return 0.0;
    float d = 0.0;
    float cover = l.g;
    if (cover > 0.01) {
        vec4 air = td_air();
        // the shear through the layer (the wind aloft against the middle layer's; below it, the
        // middle layer's against the low wind)
        vec2 sv = uCloudUpperWind - td_mid_wind();
        float sl = length(sv);
        // altostratus where the middle cover is thick, and over steady rain from a deep cloud (the
        // shield of a front: about 0.4 mm/h and more); drizzle falls from a low stratus deck and
        // leaves the middle layer as it is
        float steady = smoothstep(0.22, 0.45, w.b) * smoothstep(0.15, 0.4, cover)
                     * (1.0 - 0.8 * smoothstep(0.6, 0.92, l.r) * (1.0 - smoothstep(0.35, 0.6, w.b)));
        float sheet = td_saturate(smoothstep(0.6, 0.92, cover) + steady);
        // the layer's temperature: the ground's (the cell's) less a standard lapse up to the middle of
        // the layer, from a ground some way under the cloud base
        float t_mid = td_celsius(w) - 0.0065 * (td_mid_base_m() + 300.0 - max(td_base_m() - 1000.0, 0.0));
        float ice = smoothstep(-8.0, -20.0, t_mid);
        float thick = mix(550.0, TD_MID_THICK, sheet);
        const float sp = 440.0;
        float big = td_noise2(q / 21000.0, 13), sl_m = 3000.0 * big;
        big = smoothstep(0.2, 0.8, big);
        float patchy = cover * (0.55 + 0.9 * big);
        // (tufts and turrets are heaps, drawn with the low cloud's: td_tufts)
        float castl, tufts = td_tuft_share(w, l, castl);
        if (z >= 0.0) {
            float h = z / thick;
            // altocumulus: rafts of cells grown in the model (td_cells_tap: a thin, moist layer that overturns): close cells
            // with narrow gaps (perlucidus), where there is less of it small tufts apart from each other (floccus), and across
            // a strong shear rolls (undulatus). About 500 m from one to the next, a tuft 210, some two to three times as large
            // as others: 2.5 to 6 degrees at 45 degrees up, as photographs have them. An element is a thin cloud, some 80 to
            // 230 m deep, that thins out to its rim over a degree or more: no solid with an edge (optical depth about 4 in its
            // middle, uneven: its shading)
            float ztop = 200.0, acv = 0.0, ac_lit = 1.0;
            bool cells = sheet < 0.99 && z < 300.0;
            if (cells || sheet > 0.0) { td_ac_at(q, cover, 1.0 - 0.5 * tufts); cells = cells && td_ac_v.x > 0.0; }
            float closed = sheet > 0.0 ? mix(td_ac_closed, 1.0, steady) : 1.0;     // (steady rain falls from a closed sheet)
            if (cells) {
                // (elements narrower than two or three pixels are drawn as their mean, a patch's even sheen: as single dots they
                // are salt strewn on the sky)
                float foot = td_px_rad * td_view_m, wide = mix(300.0, 110.0, td_ac_v.y), kel = smoothstep(0.65, 0.35, foot / wide);
                float pc = td_ac_v.x, und = mix(0.3, 1.0, smoothstep(9.0, 18.0, sl)) * (1.0 - 0.6 * td_ac_v.y), e = 0.5;
                if (kel > 0.0) { td_ac_w = 560.0 * (td_noise2x2(q / 1150.0, 27) - 0.5); e = td_ac_cell(q, und); }
                ztop = td_ac_v.z;
                float se = sqrt(e), zt = ztop * (0.4 + 0.6 * se), zb = 0.3 * ztop * (1.0 - se);
                // (how much of the sample's slice the element fills, not whether a point in it was hit: the slices of a ray add up to
                // the element's whole depth wherever they begin. By points, one or two of which met an element, each pixel drew
                // another depth, and every tuft stood in a cloud of white grains)
                float deep = zt - zb, th = clamp((0.5 * deep + 15.0) / 85.0, 0.0, 1.0), slice = max(td_mid_dz, 85.0), mid = 0.5 * (zt + zb);
                float hf = deep > 140.0 ? 0.5 * deep - 27.5 : 85.0 * th * th * th * (1.0 - 0.5 * th);
                acv = max(min(z + 0.5 * slice, mid + hf) - max(z - 0.5 * slice, mid - hf), 0.0) / slice;
                float n = 0.5, rim = e * (0.3 + 0.7 * smoothstep(0.0, 0.7, e));
                if (acv > 0.0 && e > 0.0 && !td_mid_coarse) {
                    // (cotton: lobes some 230 m wide, on them flecks down to some tens of metres and, where a pixel is under some
                    // 10 m, their small billows; each lobe lit on its side to the light and dull on the other. They cut into the
                    // element's rim, which is ragged so and not blurred, and end there in threads, not in drops: the noise is
                    // the other way round there)
                    float fk = kel * smoothstep(40.0, 14.0, foot);
                    if (fk > 0.0) {
                        // (a slice of the noise that changes along the layer: the same lobes again every 2100 m stood in the sky
                        // as a weave; drawn out upwards, so that a lobe keeps its edge in the sum along a ray)
                        vec3 c = vec3(q.x, 0.5 * z + sl_m, q.y);
                        vec4 da = td_detail_noise(c / 2100.0 + 0.4), db = td_detail_noise((c + td_mid_sun * 110.0) / 2100.0 + 0.4);
                        float lobe = (da.g - 0.6) * 1.1 + (da.b - 0.6) * 0.8, inner = smoothstep(0.15, 0.6, e), fine = 0.0;
                        float fleck = td_detail_noise(vec3(0.8 * c.x + 0.6 * c.z, c.y, 0.8 * c.z - 0.6 * c.x) / 430.0 + 0.2).g - 0.6;
                        float near_k = smoothstep(13.0, 6.0, foot);
                        if (near_k > 0.0) fine = 0.35 * near_k * (td_detail_noise(vec3(0.6 * c.x - 0.8 * c.z, c.y, 0.8 * c.x + 0.6 * c.z) / 310.0 + 0.7).g - 0.6);
                        n = td_saturate(0.5 + 1.6 * fk * (lobe + (2.0 * inner - 1.0) * (0.6 * fleck + fine)));
                        rim = mix(rim, smoothstep(0.0, mix(0.85, 1.3, td_ac_v.y), e - 0.5 * (1.0 - e) * (0.5 - 0.7 * lobe + 0.2 * fleck + 0.5 * fine)), fk);
                        ac_lit = clamp(1.0 + fk * (lobe - (db.g - 0.6) * 1.1 - (db.b - 0.6) * 0.8), 0.5, 1.5);
                    }
                    // (towards the light: what stands half the way out of the layer there)
                    float up_m = (0.8 * ztop - z) / max(td_mid_sun.y, 0.2);
                    float e2 = kel > 0.0 && up_m > 0.0 ? td_ac_cell(q + td_mid_sun.xz * (0.5 * up_m), und) : e;
                    float up2 = (ztop * (0.4 + 0.6 * sqrt(e2)) - z) / max(td_mid_sun.y, 0.2);
                    // (and seen from below its thick middle is grey and its thin rim bright, from above the other way round)
                    ac_lit *= clamp(1.0 + 0.6 * (e - e2), 0.7, 1.3) * (1.2 + td_mid_from * (0.4 * e * e - 0.12));
                    td_mid_od = max(up2, 0.0) * e2 * e2 * (2.2 - 1.2 * e2);
                }
                acv *= td_saturate(mix(1.3, 2.4, td_ac_v.y) * rim - mix(0.12, 0.6, td_ac_v.y) * (1.0 - n)) * mix(mix(0.1, 0.45, e), 1.5, n) * smoothstep(0.05, 0.6, td_ac_in);
                // (their mean: what they let through straight up, and at a slant about as much as they do)
                float part = 1.0 - 0.3 * tufts;
                acv = mix(0.14 * max(pc - mix(0.14, 0.2, td_ac_v.y), 0.0) * smoothstep(0.04, 0.5, td_ac_in) * smoothstep(0.0, 40.0, z) * (1.0 - smoothstep(60.0, 260.0, z)), acv, kel) * part;
                ztop = max(zt, 60.0);
            }
            float u = z / max(ztop, 1.0);
            float asn = sheet > 0.0 ? td_noise2(q / 33000.0, 14) : 0.5;
            float as = (0.55 + 0.45 * asn) * smoothstep(0.0, 0.2, h) * (1.0 - smoothstep(0.65, 1.0, h)) * cover * closed;
            if (sheet > 0.01 && as > 0.0 && !td_mid_coarse) {
                // its underside uneven and faintly striated along the wind aloft (fall streaks
                // smoothed out in the sheet), not a flat ceiling
                vec2 r = td_turn(uCloudTurnMid, q);
                vec4 st = td_shape_nt(vec3(r.x / 9000.0, z / 2400.0 + 0.31, r.y / 1500.0), q / 9000.0);
                as *= mix(0.75, 1.15, st.r) * smoothstep(0.0, 0.25, h - 0.12 * (st.g - 0.5));
            }
            d = mix(acv, as, sheet);
#if !defined TD_SMALL_MAP
            if (detail > 0.0 && d > 0.0 && sheet > 0.0) {
                float er = 1.0 - sheet * td_detail_noise(vec3(q.x, z, q.y) / 1200.0).g;
                d = mix(d, td_saturate(td_remap(d, er * 0.2 * detail, 1.0, 0.0, 1.0)), sheet);
            }
#endif
            // Kelvin-Helmholtz billows on the top: breaking waves across the shear, their crests
            // leaning over downstream; in patches some tens of kilometres across
            // (a continuous layer's top: an altostratus, or altocumulus where it closes into a sheet)
            // (a train of them lasts some minutes and spans a few to ten crests, in a few patches; each
            // crest a segment some wavelengths long, not a line ruled across the sky; far off, where the
            // crests seen at a slant crowd to under some ten pixels apart, they are left out: a dense,
            // regular fan of lines converging on the horizon; clouds-v4, from 3 to 7 pixels)
            float kh = smoothstep(2.2, 1.0, air.z) * smoothstep(0.55, 0.9, max(patchy, sheet)) * closed;
            if (kh > 0.0) kh *= smoothstep(0.62, 0.8, td_noise2(q / 26000.0, 29));
            // (one of two spacings, by the place)
            float lam = kh > 0.0 && td_noise2(q / 40000.0, 30) < 0.5 ? 1750.0 : 2450.0;
            if (td_view_m > 0.0) kh *= smoothstep(8.0, 20.0, lam * 3000.0 / (0.0019 * td_view_m * td_view_m));
            if (kh > 0.01) {
                float top = mix(160.0, 0.75 * thick, sheet);
                float amp = min(0.32 * lam, TD_MID_THICK - top);
                float zr = (z - top) / amp;
                if (zr > -0.2 && zr < 1.0) {
                    vec2 rk = td_turn(uCloudTurnMidShear, q);
                    float x = rk.x / lam + 0.35 * td_noise2(q / 6300.0, 31);
                    float f = fract(x - 0.22 * max(zr, 0.0) * max(zr, 0.0));
                    float crest = smoothstep(0.0, 0.6, f) * (1.0 - smoothstep(0.72, 0.86, f));
                    // (each crest its own height, and broken along its length)
                    float ci_h = fract(sin(floor(x) * 12.9898 + 4.1) * 43758.55);
                    float seg = smoothstep(0.35, 0.6, td_noise2(vec2(x * 0.7, rk.y / 5200.0), 33));
                    float bill = smoothstep(0.0, 0.15, crest * mix(0.45, 1.0, ci_h) - max(zr, 0.0)) * kh * seg;
                    d = max(d, bill * mix(0.7, 1.0, sheet));
                }
            }
            // (an altostratus' ice: optical depth about 2 to 6 straight up, translucidus, the sun as
            // through ground glass; 10 to 20 over steady rain, opacus)
            td_mid_k = mix(mix(0.028, 0.02, ice), mix(mix(0.0018, 0.0055, asn), 0.011, steady), sheet);
            td_mid_ice = mix(ice, max(ice, 0.6), sheet);
            td_mid_sheet = sheet;
            td_mid_lit = mix(0.65, 1.0, smoothstep(0.0, 0.6, mix(u, h, sheet))) * mix(ac_lit, 1.0, sheet);
            if (sheet > 0.1) td_mid_od = -1.0;
            else if (td_mid_od > 0.0) td_mid_od *= td_mid_k;
        } else if (cover > 0.05) {
            // fall streaks: under glaciated elements, in air that is not near saturation below; each
            // streak trails behind its element by the shear between the layer and the low wind
            float dry = (1.0 - smoothstep(0.75, 0.92, air.y)) * (1.0 - smoothstep(0.05, 0.25, w.b));
            float virga = ice * dry * (1.0 - sheet) * smoothstep(0.08, 0.3, cover);
            if (virga > 0.01) {
                float D = -z;
                vec2 sv2 = td_mid_wind() - uWindVector * 1.4;
                // lag = dU/dz D^2 / (2 v_fall), ice falling about 0.8 m/s, the shear over ~3 km
                vec2 lag = sv2 * (D * D / (2.0 * 0.8 * 3000.0));
                vec2 ql = q + lag;
                // (groups of elements shed, some ten kilometres wide: all of them at once closed the gaps to a white ceiling)
                virga *= smoothstep(0.48, 0.7, td_noise2(ql / 9000.0, 34)) * smoothstep(0.42, 0.62, td_noise2(ql / 750.0, 24));
                if (virga > 0.01) {
                    // (the element it falls from: the layer's own there. A streak is drawn from the place it comes from, so it
                    // hangs together all the way down, thinning to a point)
                    td_ac_at(ql, cover, 1.0 - 0.5 * tufts);
                    td_ac_w = 560.0 * (td_noise2x2(ql / 1150.0, 27) - 0.5);
                    float e = td_ac_v.x > 0.0 ? td_ac_cell(ql, mix(0.3, 1.0, smoothstep(9.0, 18.0, sl)) * (1.0 - 0.6 * td_ac_v.y)) : 0.0;
                    float edge = 0.15 + 0.5 * D / TD_MID_VIRGA, there = smoothstep(edge, 0.8, e);
                    // (how far on the next sample falls from: where that is another element, all of them as a veil, and the
                    // threads only where it is in the same one)
                    float on = length(td_mid_dq - sv2 * (D / (0.8 * 3000.0)) * td_mid_dv) + td_px_rad * td_view_m;
                    float fk = smoothstep(240.0, 80.0, on), fib = 0.5;
                    there = mix(there, 0.5 * td_ac_v.x * (1.0 - edge), smoothstep(200.0, 700.0, on));
                    if (fk > 0.0) fib = mix(0.5, td_noise2(ql / 120.0, 32), fk);
                    d = virga * there * td_virga_fall(D) * mix(0.35, 1.0, fib) * 0.8;
                }
                td_mid_k = 0.0024;
                td_mid_ice = 1.0;
                td_mid_lit = 0.9;
            }
        }
    }
    return d;
}

// The size of a pixel where the ray meets the high cloud (metres, along the ray's slant; set by
// td_add_high, 0 otherwise): fibres finer than a couple of pixels are drawn as their mean.
float td_high_px = 0.0;

/*
    The high cloud over q (metres, moving with the clouds): x its optical depth straight up, y how
    much of it is a smooth veil (cirrostratus, whose smooth crystals make the halos). Cirrus is falling ice: generating
    cells near its top shed crystals that trail behind through slower air, the larger ones faster, drawn out into threads by
    the turbulence. The pictures are grown that way (td_pattern: tools/clouds, 72 km along the wind by 24 km across); which
    of them, by the air it is in:
      cirrus fibratus: patches combed into long fibres along the wind aloft (little shear);
      cirrus uncinus: tufts with falling, hooked trails, where the wind aloft
        outruns the middle layer's (shear over about 6 m/s, all of them over 18);
      cirrus spissatus: dense patches where the cover is high (greyish against the sun);
      cirrostratus: a veil over the whole sky where the cover is near full, faintly fibrous;
      cirrocumulus: small cells and ripples in patches;
      Kelvin-Helmholtz billows: where the 500-250 hPa layer's bulk Richardson number is low, the
        cirrus in a patch is combed into regular bands across the shear.
*/
vec2 td_high_cloud(vec2 q, vec4 l) {
    float cover = l.b;
    if (cover < 0.01) return vec2(0.0);
    float hook = smoothstep(6.0, 18.0, length(uCloudUpperWind - td_mid_wind()));
    // (a slow bend across the wind, a few kilometres over tens, and some more over hundreds)
    vec2 bend = vec2(td_noise2(q / 70000.0, 61), td_noise2(q / 250000.0, 66)) - 0.5;
    vec2 r = td_turn(uCloudTurnHigh, q) + vec2(0.0, bend.x * 9000.0 + bend.y * 24000.0);
    // the patches: as much of the sky as the cover asks for, tens of kilometres across, drawn out along the wind aloft
    float ck = smoothstep(0.1, 0.5, cover);
    vec2 rp = r / vec2(60000.0, 19000.0);
    float pat = td_noise2(rp, 62) * 0.65 + td_noise2(rp * 2.7 + 3.1, 63) * 0.35;
    float thr = 0.85 - 1.05 * cover;
    float present = smoothstep(thr - 0.12, thr + 0.28, pat);
    // (the footprint of a pixel is long at a slant: a little sharper than its length asks, which the frames even out)
    float px = td_high_px > 0.0 ? 0.6 * td_high_px : 200.0;
    vec2 uv = r / vec2(72000.0, 24000.0);
    vec4 c = td_pattern(uv, 1.0, clamp(log2(px / 62.5), 0.0, 4.0));
    // nearer than the picture resolves its threads go on finer
    float near_k = smoothstep(60.0, 25.0, px);
    float thread = c.a;
    if (near_k > 0.0) thread = mix(thread, td_tile(uv * vec2(3.7, 4.3) + 0.21, 1.0, clamp(log2(px / 14.5), 0.0, 4.0)).a, 0.6 * near_k);
    float ci = mix(c.r, 1.35 * c.g, hook) + smoothstep(0.35, 0.8, cover) * 1.5 * c.b;
    ci *= present * mix(0.45, 1.75, thread) * mix(0.75, 1.25, ck);
    // Kelvin-Helmholtz bands across the shear, sharp-crested, a few kilometres apart
    float kh = smoothstep(2.2, 1.0, td_air().w) * smoothstep(0.55, 0.75, td_noise2(q / 30000.0, 69));
    // (not where the bands, seen at a slant, crowd to a few pixels apart: a fan of lines on the horizon)
    if (td_high_px > 0.0) kh *= smoothstep(3.0, 7.0, 2500.0 / td_high_px);
    if (kh > 0.01) {
        // (spaced in one of two ways, by the place; each crest has its own length, 4 to 11 km, its own place along the front
        // and thins out to its ends: not ruled from one edge of the sky to the other)
        vec2 rk = td_turn(uCloudTurnHighShear, q);
        rk.x += 2600.0 * td_noise2(q / 9000.0, 71) + 700.0 * td_noise2(q / 3000.0, 72);
        float side = td_noise2(q / 50000.0, 70) < 0.5 ? 1500.0 : 2100.0, edge = smoothstep(0.0, 0.04, abs(td_noise2(q / 50000.0, 70) - 0.5));
        float n = floor(rk.x / side), f = rk.x / side - n;
        vec4 h = td_hash4(vec3(n, floor(rk.y / 16000.0 + 0.37 * n), 73.0));
        float along = abs(fract(rk.y / 16000.0 + 0.37 * n) - mix(0.4, 0.6, h.x)) * 16000.0, len = mix(2000.0, 5500.0, h.y * h.y);
        float ends = 1.0 - smoothstep(0.25, 1.0, along / len);
        f = smoothstep(0.0, 0.5, f) * (1.0 - smoothstep(0.6, 0.85, f));
        ci = mix(ci, max(ci, present * 0.7) * mix(0.35, 1.1, f), kh * edge * ends);
    }
    // the veil, near full cover; faint fibres in it
    float veil = smoothstep(0.6, 0.95, cover) * (0.22 + 0.25 * c.r + 0.25 * c.a);
    // cirrocumulus: cells a hundred metres or so across, in patches, in rows where the shear is strong
    float spot = smoothstep(0.55, 0.75, td_noise2(rp * 1.7 + 9.3, 64)) * cover;
    float cc = 0.0;
    if (spot > 0.01) {
        float cp = td_noise2(q / 2600.0, 65);
        vec4 e = td_cells_tap(td_turn(uCloudTurnHighShear, q), 4200.0, px);
        // (cells narrower than two or three pixels: their mean, an even veil)
        cc = spot * mix(0.05 + 0.45 * cp, smoothstep(0.75 - 0.5 * cp, 1.15 - 0.4 * cp, mix(e.g, e.a, 0.7 * hook)), smoothstep(0.55, 0.25, px / 65.0)) * smoothstep(0.2, 0.5, cp);
    }
    return vec2((max(ci, veil) + 0.6 * cc) * TD_HIGH_DEPTH, veil / max(max(ci, veil), 1e-3) * smoothstep(0.6, 0.95, cover));
}

// Extinction (per block) for a density from td_density; snow (cold) blocks more light than rain.
float td_extinction(vec2 d, float celsius) {
    float snow = 1.0 - td_lstep(-1.0, 2.0, celsius);
    return (d.x * TD_CLOUD_EXTINCTION + d.y * TD_RAIN_EXTINCTION * (1.0 + 1.5 * snow)) * td_mpb();
}

#endif

/*
    The light's direction for the cloud shadows when the sun or moon is close to the horizon: no lower
    than 1.7 degrees up (light from there already crosses some 40 km of cloud layer). The shadows go on
    through sunset and sunrise with it: they once ended at 0.9 degrees, and for the seconds before the
    sun was down everything they had kept dark (Photon's light shafts, all over the sky, the undersides
    of decks) was in full orange sunlight. Only the slope counts, so it is not normalised.
*/
const float TD_LOW_LIGHT = 0.03;
bool td_light_down(vec3 light_dir) {
    return light_dir.y < -0.06;
}
vec3 td_shade_dir(vec3 light_dir) {
    return vec3(light_dir.x, max(light_dir.y, TD_LOW_LIGHT), light_dir.z);
}

/*
    The cosine of the light's angle to a level sheet of cloud (mu0), on the round Earth: a layer 1 km deep
    is never crossed at less than about sqrt(2 H / R), 1 degree.
*/
float td_mu0(float y) {
    return sqrt(max(y, 0.0) * max(y, 0.0) + 0.0003);
}

/*
    A level deck takes in the sunlight crossing its top, E mu0 per area: under a sun lower than 10 degrees
    ever less (a heap still turns its side to it). 1 above that, where the decks' light was fitted.
*/
float td_grazing(float y) {
    return min(1.0, td_mu0(y) / 0.174);
}

#if !defined TD_NO_CLOUD_SHADOW
/*
    How much sunlight (or moonlight) gets through the regional clouds to world position p,
    coming from light_dir (world space, pointing at the light). 1 when clear.
*/
float td_sun_transmittance(vec3 p, vec3 light_dir, float deep_only) {
    if (!td_active() || td_light_down(light_dir)) return 1.0;
    light_dir = td_shade_dir(light_dir);
    float lo = max(p.y, uCloudBaseAltitudeY - 900.0 / td_mpb());
    float hi = uCloudTopAltitudeY;
    if (lo >= hi) return 1.0;
    float t0 = (lo - p.y) / light_dir.y, t1 = (hi - p.y) / light_dir.y;
    const int STEPS = 6;
    float dt = (t1 - t0) / float(STEPS);
    float od = 0.0;
    for (int i = 0; i < STEPS; i++) {
        vec3 s = p + light_dir * (t0 + (float(i) + 0.5) * dt);
        od += td_density(s, deep_only, 0.0).x * TD_CLOUD_EXTINCTION * td_mpb() * dt;
    }
    return exp(-0.35 * od);   // light scattered forwards through cloud still arrives in part
}

/*
    Cloud shadow on the ground (or anything) at world position p: how much of the direct light
    from light_dir gets through every layer, 1 in the open. Dense near the base, where most
    clouds are; samples 4 to 16.
*/
float td_ground_shadow(vec3 p, vec3 light_dir, int samples, float dither) {
    if (!td_active() || td_light_down(light_dir)) return 1.0;
    light_dir = td_shade_dir(light_dir);
    float mpb = td_mpb();
    float base = td_base_m(), tropo = td_tropo_m();
    float hm0 = td_alt(p.y);
    float od = 0.0, od_hi = 0.0;
    float saved_lod = td_lod;
    td_lod = 1.0;
    // the low layer and the towers: most samples in the first 2.5 km above the base
    // (no cloud above the tops where the light crosses the low cloud, unless an anvil
    // spreads there: the samples go no higher than them)
    vec2 xc = p.xz + light_dir.xz * ((td_y(base + 1500.0) - p.y) / light_dir.y);
    vec4 wc = td_sample(xc);
    float lid = wc.g < 0.42 && td_anvils(xc).r < 0.01 ? base + wc.g * (tropo - base) + 600.0 : 1e9;
    float lo = max(hm0, base), hi = min(tropo, lid);
    if (lo < hi) {
        for (int i = 0; i < 16; i++) {
            if (i >= samples) break;
            float f = (float(i) + dither) / float(samples);
            float a = mix(lo, hi, f * f), b = mix(lo, hi, min(1.0, (f + 1.0 / float(samples)) * (f + 1.0 / float(samples))));
            if (a > lid) break;
            float ya = td_y(a);
            vec3 s = p + light_dir * ((ya - p.y) / light_dir.y);
            od += td_density(s, 0.0, 0.0).x * TD_CLOUD_EXTINCTION * (b - a) / light_dir.y;
        }
    }
    // the middle layer, two samples
    float mb = td_mid_base_m();
    if (hm0 < mb + TD_MID_THICK) {
        // (low in the layer, where the altocumulus' elements are, and higher up in an altostratus)
        for (int i = 0; i < 2; i++) {
            float a = mb + (i == 0 ? 110.0 : 1000.0);
            vec3 s = p + light_dir * ((td_y(a) - p.y) / light_dir.y);
            vec4 w = td_sample(s.xz), l = td_layers(s.xz);
            vec2 q = (s.xz - uCloudDriftMidXZ) * mpb;
            od_hi += td_mid_cloud(q, s.xz * mpb, a, w, l, 0.0) * td_mid_k * (i == 0 ? 300.0 : 1500.0) / light_dir.y;
        }
    }
    // the high cloud
    float hh = td_high_m();
    if (hm0 < hh) {
        vec3 s = p + light_dir * ((td_y(hh) - p.y) / light_dir.y);
        od_hi += td_high_cloud((s.xz - uCloudDriftHighXZ) * mpb, td_layers(s.xz)).x / max(light_dir.y, 0.1);
    }
    td_lod = saved_lod;
    // light scattered forwards through the cloud still arrives in part (through the thin sheets high up less: what they pass
    // on scattered comes from all over the sky, as the sky's light on the ground)
    return exp(-0.4 * od - 0.7 * od_hi);
}

#endif

#if !defined TD_NO_CLOUD_DRAWING
/*
    The higher layers' shade on cloud below them: of the direct light from light_dir, x what still
    comes straight through the middle layer (with_mid) and the high cloud above p, y what they pass
    on scattered (light from the grey underside of an altostratus deck, from all over the sky above).
    (1, 0) with nothing above. A thick deck turns the heaps under it from sunlit white to flat grey,
    a thin veil only dims them a little. Two-stream total transmission of a layer of optical depth
    od, forward-peaked (g 0.85): 1 / (1 + 0.75 od (1 - g)); the direct share as for the ground's
    shadow (exp(-0.4 od), the forward scattering counted in it).
*/
// (the light that comes through a layer of that depth)
vec2 td_shade_of(float od, vec3 light_dir) {
    if (!td_active() || td_light_down(light_dir)) return vec2(1.0, 0.0);
    float direct = exp(-0.4 * od);
    float total = 1.0 / (1.0 + 0.1125 * od);
    // (what a level layer passes on scattered is fed by the light crossing its top: little under a grazing sun)
    return vec2(direct, max(total - direct, 0.0) * td_grazing(light_dir.y));
}
#if defined TD_SMALL_MAP
// (from the grid's cover alone: a sheet as deep as altostratus is on average, or that share of the sky in elements)
vec2 td_high_shade(vec3 p, vec3 light_dir) {
    vec3 dir = td_shade_dir(light_dir);
    float hh = td_high_m();
    if (td_alt(p.y) >= hh) return vec2(1.0, 0.0);
    return td_shade_of(0.45 * td_layers(p.xz + dir.xz * ((td_y(hh) - p.y) / dir.y)).b / max(dir.y, 0.1), light_dir);
}
vec2 td_upper_shade(vec3 p, vec3 light_dir) {
    vec2 h = td_high_shade(p, light_dir);
    vec3 dir = td_shade_dir(light_dir);
    float mb = td_mid_base_m() + 250.0;
    if (td_alt(p.y) >= mb - 250.0) return h;
    vec2 xz = p.xz + dir.xz * ((td_y(mb) - p.y) / dir.y);
    float cover = td_layers(xz).g, steady = smoothstep(0.22, 0.45, td_sample(xz).b) * smoothstep(0.15, 0.4, cover);
    float sheet = td_saturate(smoothstep(0.6, 0.92, cover) + steady);
    vec2 m = td_shade_of(mix(3.0, cover * mix(4.3, 13.0, steady), sheet) / dir.y, light_dir);
    m = mix(vec2(1.0, 0.0), m, mix(0.5 * cover, 1.0, sheet));
    return vec2(h.x * m.x, h.x * m.y + h.y * (m.x + m.y));
}
#else
// (the optical depth of the high cloud above p, towards the light)
float td_high_shade_od(vec3 p, vec3 light_dir) {
    if (!td_active() || td_light_down(light_dir)) return 0.0;
    light_dir = td_shade_dir(light_dir);
    float hh = td_high_m(), od = 0.0;
    float saved_lod = td_lod;
    td_lod = max(td_lod, 1.0);
    if (td_alt(p.y) < hh) {
        vec3 s = p + light_dir * ((td_y(hh) - p.y) / light_dir.y);
        vec4 l = td_layers(s.xz);
        if (l.b >= 0.01) od = td_high_cloud((s.xz - uCloudDriftHighXZ) * td_mpb(), l).x / max(light_dir.y, 0.1);
    }
    td_lod = saved_lod;
    return od;
}
// (and of the middle layer: one sample low in it, for an altocumulus' elements and the sheet of an altostratus
// alike: its depth through the sheet, deeper where the cover is thick)
float td_mid_shade_od(vec3 p, vec3 light_dir) {
    if (!td_active() || td_light_down(light_dir)) return 0.0;
    light_dir = td_shade_dir(light_dir);
    float mpb = td_mpb(), mb = td_mid_base_m(), od = 0.0;
    float saved_lod = td_lod;
    td_lod = max(td_lod, 1.0);
    if (td_alt(p.y) < mb) {
        // (through the middle of the elements, 110 m up, or low in a sheet)
        float a = mb + mix(110.0, 250.0, smoothstep(0.6, 0.92, td_layers((p + light_dir * ((td_y(mb) - p.y) / light_dir.y)).xz).g));
        vec3 s = p + light_dir * ((td_y(a) - p.y) / light_dir.y);
        vec4 w = td_sample(s.xz), l = td_layers(s.xz);
        if (l.g + l.a >= 0.01) {
            vec2 q = (s.xz - uCloudDriftMidXZ) * mpb;
            od = td_mid_cloud(q, s.xz * mpb, a, w, l, 0.0) * td_mid_k * mix(200.0, 1600.0, smoothstep(0.6, 0.92, l.g)) / light_dir.y;
        }
    }
    td_lod = saved_lod;
    return od;
}
vec2 td_high_shade(vec3 p, vec3 light_dir) {
    return td_shade_of(td_high_shade_od(p, light_dir), light_dir);
}
vec2 td_upper_shade(vec3 p, vec3 light_dir) {
    return td_shade_of(td_mid_shade_od(p, light_dir) + td_high_shade_od(p, light_dir), light_dir);
}
#endif

#endif

// A cheaper, softer cloud shadow from the grid alone (three texture reads, no noise), for vertex shaders.
float td_sun_transmittance_fast(vec3 p, vec3 light_dir) {
    if (!td_active() || td_light_down(light_dir)) return 1.0;
    light_dir = td_shade_dir(light_dir);
    float base = uCloudBaseAltitudeY, span = max(uCloudTopAltitudeY - base, 1.0);
    float od = 0.0;
    for (int i = 0; i < 3; i++) {
        float lo = base + span * (i == 0 ? 0.0 : (i == 1 ? 0.1 : 0.35));
        float hi = base + span * (i == 0 ? 0.1 : (i == 1 ? 0.35 : 1.0));
        float h = max(0.5 * (lo + hi), p.y);
        vec4 w = td_sample(p.xz + light_dir.xz * ((h - p.y) / light_dir.y));
        float inside = td_saturate((td_cloud_top(w) - lo) / (hi - lo));
        od += w.r * inside * (hi - lo) / light_dir.y * td_mpb() * TD_CLOUD_EXTINCTION * 0.5;
    }
    return exp(-0.35 * od);
}

// How much the sky's light is dimmed under the clouds over world (x, z): 1 clear, ~0.25 under a supercell.
float td_ambient_dim(vec2 xz) {
    vec4 w = td_sample(xz);
    vec4 l = td_layers(xz);
    float thickness = w.r * (0.35 + 2.2 * w.g) + 0.3 * l.g * l.g;
    return mix(1.0, 0.25, 1.0 - exp(-1.2 * thickness));
}

// The same over the player, without a texture lookup (cheap, for per-frame colours).
float td_ambient_dim_here() {
    if (uWeatherActive < 0.5) return 1.0;
    float thickness = uWeatherHere.x * (0.35 + 2.2 * uWeatherHere.y);
    return mix(1.0, 0.25, 1.0 - exp(-1.2 * thickness));
}

#if !defined TD_NO_CLOUD_DRAWING     // (as far as the flashes)
// --- light ----------------------------------------------------------------------------------

float td_hg(float c, float g) {
    float g2 = g * g;
    return (1.0 - g2) / (12.5663706 * pow(max(1.0 + g2 - 2.0 * g * c, 1e-4), 1.5));
}

// Phase of cloud droplets as earlier versions had it (three Henyey-Greenstein lobes; kept for packs
// that call it): a sharp forward peak, a broad forward lobe, and a weak backward one.
float td_cloud_phase(float c, float g) {
    return 0.55 * td_hg(c, 0.85 * g) + 0.3 * td_hg(c, 0.35 * g) + 0.15 * td_hg(c, -0.3 * g);
}

// Draine's phase function (Draine 2003): Henyey-Greenstein with a cos^2 term (alpha) that lifts the
// sides and the back, as Mie scattering by a droplet does.
float td_draine(float c, float g, float a) {
    float g2 = g * g;
    return 0.0795775 * (1.0 - g2) / pow(max(1.0 + g2 - 2.0 * g * c, 1e-6), 1.5)
         * (1.0 + a * c * c) / (1.0 + a * (1.0 + 2.0 * g2) / 3.0);
}

/*
    Single scattering by cloud droplets: Jendersie and d'Eon's (2023) fit of Mie theory, a
    Henyey-Greenstein lobe and a Draine lobe, for droplets 15 um across (an effective radius of
    about 7 um, a cumulus' or a stratus'): g_HG = exp(-0.0990567 / (d - 1.67154)) = 0.9926 (the
    diffraction peak, a degree wide: the silver lining of an edge right against the sun),
    g_D = 0.580, alpha = 25.0, w_D = 0.493 (the broad lobe, the sides, and a lift towards the back,
    where the glory and the fogbow are).
*/
float td_mie_phase(float c) {
    return 0.507 * td_hg(c, 0.9926) + 0.493 * td_draine(c, 0.580, 25.0);
}

/*
    Single scattering by ice crystals (cirrus, cirrostratus, the ice of an anvil and of altostratus):
    rough, irregular crystals have a narrower diffraction peak and a weaker broad lobe than droplets
    (asymmetry about 0.75; Baum et al. 2005, Yang et al. 2013) and no fogbow; smooth hexagonal
    plates and columns add the 22 and 46 degree halos (the refraction minimum through 60 and 90
    degree prism angles), their inner edges sharp and reddish. halo: the share of smooth crystals
    (most of a cirrostratus veil; few in cirrus and in an anvil, where the crystals are rimed and
    aggregated). Returns the phase for red, green and blue (the halos' colour).
*/
vec3 td_ice_phase(float c, float halo) {
    float p = 0.42 * td_hg(c, 0.975) + 0.52 * td_hg(c, 0.62) + 0.06 * td_hg(c, -0.3);
    float th = acos(clamp(c, -1.0, 1.0));
    // (the minimum deviation for red, green and blue light: 21.7, 22.0, 22.4 degrees; the ring falls
    // off sharply inside and slowly outside)
    vec3 d22 = (th - vec3(0.3787, 0.3840, 0.3910)) / vec3(0.0045, 0.0045, 0.0045);
    vec3 r22 = exp(-max(d22, 0.0) * 0.15) * step(0.0, d22) + exp(-d22 * d22) * (1.0 - step(0.0, d22));
    vec3 d46 = (th - vec3(0.7925, 0.8029, 0.8168)) / vec3(0.007, 0.007, 0.007);
    vec3 r46 = exp(-max(d46, 0.0) * 0.1) * step(0.0, d46) + exp(-d46 * d46) * (1.0 - step(0.0, d46));
    return vec3(p) * (1.0 - 0.12 * halo) + halo * (0.35 * r22 + 0.022 * r46);
}

/*
    The colour of the sunlight that reaches height hm (metres above sea level) with the sun at
    sine of elevation mu, after the air it crossed: white high in the sky, golden low down, red
    and gone as it sets. High clouds keep the sun a little after it set on the ground. 1 for
    the sun at the zenith at sea level.
*/
vec3 td_sun_tint(float mu, float hm) {
    hm = max(hm, 0.0);
    float dip = sqrt(2.0 * hm / 6.371e6);       // how far below the horizon the sun still shows
    float e = mu + dip;
    float deg = asin(clamp(e, -1.0, 1.0)) * 57.29578;
    float airmass = 1.0 / (max(e, 0.0) + 0.50572 * pow(max(deg, 0.0) + 6.07995, -1.6364));
    vec3 rayleigh = vec3(0.0458, 0.1076, 0.2646) * exp(-hm / 8000.0);
    float aerosol = 0.08 * exp(-hm / 1500.0);
    vec3 zenith = exp(-(vec3(0.0458, 0.1076, 0.2646) + 0.08));
    return exp(-(rayleigh + aerosol) * airmass) / zenith * smoothstep(-0.015, 0.01, e);
}

// --- the middle atmosphere: noctilucent and nacreous clouds -------------------------------------

// How far from a day of the year (days, either way round the year).
float td_days_from(float doy, float day) {
    return abs(mod(doy - day + 182.5, 365.0) - 182.5);
}

/*
    Noctilucent clouds (polar mesospheric clouds): ice at about 83 km, at the coldest place in the
    atmosphere, the summer mesopause; seen from 50 to 65 degrees of latitude from late May to early
    August in the north (late November to early February in the south), most about three weeks after
    the solstice (Gadsden and Schröder 1989), and only in the deep twilight, the sun 6 to 16 degrees
    below the horizon: the ground and the lower air in the earth's shadow, the clouds still in
    sunlight, low in the sky towards the pole. Nacreous clouds (type II polar stratospheric clouds):
    ice and nitric acid at 20 to 25 km where the stratosphere is colder than about -78 degC, in the
    polar night's vortex, over 60 degrees in winter (far more often in the south), lit with the sun up
    to about 6 degrees below the horizon; their even-sized particles diffract the light into bright
    iridescent bands of pink, green and blue. Both from the camera's latitude and the date
    (uSkyContext), a climatology: the season and latitude make them possible, a slow noise says
    whether there are any tonight. dir the view ray, sun the sun's direction (below the horizon),
    sun_irr its light above the atmosphere (the pack's units); returns the light they send.
*/
vec3 td_middle_atmosphere(vec3 dir, vec3 sun, vec3 sun_irr) {
    if (uSkyContext.w < 0.5 || dir.y < -0.02 || sun.y > 0.02) return vec3(0.0);
    float lat = uSkyContext.x, alat = abs(lat), doy = uSkyContext.y;
    float nlc = smoothstep(47.0, 52.0, alat) * (1.0 - smoothstep(67.0, 74.0, alat))
              * (1.0 - smoothstep(30.0, 55.0, td_days_from(doy, lat >= 0.0 ? 193.0 : 10.0)));
    float psc = smoothstep(57.0, 66.0, alat) * (1.0 - smoothstep(35.0, 70.0, td_days_from(doy, lat >= 0.0 ? 20.0 : 205.0)))
              * (lat < 0.0 ? 1.0 : 0.45);
    if (nlc + psc < 0.01) return vec3(0.0);
    // (whether tonight has any, from the day: a slow noise over the season)
    float night = floor(doy);
    vec3 outc = vec3(0.0);
    const float R = 6371.0;
    float e = max(dir.y, 0.0);
    vec2 hd = normalize(dir.xz + vec2(1e-6, 0.0)), sd = normalize(sun.xz + vec2(1e-6, 0.0));
    float dsun = -asin(clamp(sun.y, -1.0, 1.0));             // the sun's depression here (radians)
    for (int k = 0; k < 2; k++) {
        float kk = (k == 0 ? nlc : psc) * smoothstep(0.35, 0.65, td_noise2(vec2(night / 3.0, float(k) * 7.0), 85 + k));
        if (kk < 0.01) continue;
        float h = k == 0 ? 83.0 : 22.0;
        // where the ray meets the layer: its distance (km) and how far along the ground
        float d = -R * e + sqrt(R * R * e * e + 2.0 * R * h + h * h);
        float sg = d * sqrt(1.0 - e * e);
        // the sun's depression there (it lies sg km towards the sun's side or away), and the height of
        // the earth's shadow over it (the lowest 15 to 20 km of air screen the grazing light)
        float dl = dsun - (sg / R) * dot(hd, sd);
        float shadow = dl > 0.0 ? R * (1.0 / cos(dl) - 1.0) + (k == 0 ? 18.0 : 8.0) : 0.0;
        float lit = smoothstep(-6.0, 4.0, h - shadow);
        if (lit <= 0.0) continue;
        vec2 pk = hd * sg + (k == 0 ? 1.0 : 0.3) * uCloudDriftHighXZ * td_mpb() / 1000.0;
        float tau;
        vec3 col;
        float cv = dot(dir, sun);
        if (k == 0) {
            // bands tens of kilometres apart (gravity waves), billows of 5 to 10 km across them
            // (herringbone), in patches hundreds of kilometres wide; thin: optical depth about 1e-4
            // straight down, much more along the grazing line of sight
            float pch = smoothstep(0.45, 0.75, td_noise2(pk / 400.0 + night, 86));
            // (two wave trains crossing at an angle, their crests bent and broken by the flow: not one
            // set of even stripes)
            // (clouds-v4: the waves' length wanders too, 0.7 to 1.4 times, as a gravity-wave packet's does
            // along it, so no stretch of the bands is a regular grating)
            float bw = 14.0 * td_noise2(pk / 160.0, 87) + 5.0 * td_noise2(pk / 45.0, 93);
            float wl = mix(0.7, 1.4, td_noise2(pk / 260.0, 96));
            float bands = 0.5 + 0.5 * sin(dot(pk, vec2(0.8, 0.6)) / (7.0 * wl) + bw);
            bands = mix(bands, 0.5 + 0.5 * sin(dot(pk, vec2(0.2, 0.98)) / (11.0 * wl) + 0.7 * bw),
                        smoothstep(0.35, 0.65, td_noise2(pk / 220.0, 94)));
            bands *= 0.4 + 0.6 * smoothstep(0.25, 0.6, td_noise2(pk / 70.0, 95));
            float bill = 0.5 + 0.5 * sin(dot(pk, vec2(-0.6, 0.8)) / 1.3 + 6.0 * td_noise2(pk / 30.0, 88) + 9.0 * td_noise2(pk / 11.0, 97));
            bill *= smoothstep(0.3, 0.7, td_noise2(pk / 60.0, 92));
            float n = pch * (0.25 + 0.75 * bands * bands) * mix(0.6, 1.0, bill);
            float slant = 1.0 / max(sqrt(e * e + 2.0 * h / R), 1e-3);
            tau = 1.5e-4 * n * slant;
            // (sunlight through the ozone at grazing: its red and green taken, a blue-white; particles of
            // some tens of nanometres scatter nearly as air does)
            col = vec3(0.62, 0.86, 1.0) * (0.0597 * (1.0 + cv * cv) + 0.03);
        } else {
            // lens-shaped wave clouds over mountain lee waves, iridescent: the colours turn with the angle
            // from the sun (diffraction by particles of about 2 um: bands some degrees apart)
            vec2 r = vec2(dot(pk, vec2(0.9, 0.44)), dot(pk, vec2(-0.44, 0.9)));
            float lens = smoothstep(0.62, 0.85, td_noise2(r / vec2(90.0, 25.0) + night, 89))
                       * (0.6 + 0.4 * td_noise2(r / vec2(30.0, 6.0), 90));
            float slant = 1.0 / max(sqrt(e * e + 2.0 * h / R), 1e-3);
            // (seen low, hundreds of kilometres off through the lower air's haze and extinction:
            // faded out towards the horizon, not a bright white streak along it)
            tau = 0.01 * lens * min(slant, 6.0) * smoothstep(0.04, 0.2, e);
            // (the colours shift with the particles' size across the cloud as well as with the angle:
            // mother-of-pearl, pastel bands along the lens, not a rainbow's rings round the sun)
            float th = acos(clamp(cv, -1.0, 1.0)) * 57.29578 + 6.0 * td_noise2(r / vec2(40.0, 10.0), 91);
            // (pastel: the particles' sizes spread, so each colour's bands overlap the others' and wash out
            // to about a third of full saturation; clouds-v4, from 0.56)
            vec3 irid = 0.84 + 0.16 * cos(6.2832 * (th / 9.0 + vec3(0.0, 0.33, 0.67)));
            col = irid * td_hg(cv, 0.7) * 1.5;
        }
        // (the light comes down to the viewer through the air under the layer: an air mass of 1 / sin e)
        float airm = 1.0 / max(e + 0.03, 0.03);
        outc += sun_irr * col * (1.0 - exp(-tau)) * lit * kk * exp(-0.12 * airm);
    }
    return outc;
}

// --- raymarching ----------------------------------------------------------------------------

struct TdClouds {
    vec3 scattering;      // light scattered towards the viewer
    float transmittance;  // of what lies behind
    float depth;          // apparent distance (blocks), large when nothing was hit
    float ambient;        // share of sky light, for packs that add their own flashes
};

// The light a lit sample sends to the viewer: sun (several orders of scattering), sky, ground.
struct TdLight {
    vec3 dir;          // towards the sun or moon
    vec3 color;        // its light (white for the sun when tinted)
    vec3 sky;          // light of the sky (x 4 pi)
    vec3 haze;         // the air's in-scattered light along the ray (x 4 pi)
    bool tint;         // colour the sunlight by the air it crossed (td_sun_tint)
    float cos_view;    // cosine between the view ray and the light
    float day;         // 0 at night, 1 by day
};

const float TD_ISO = 0.0795775;   // 1 / 4 pi

/*
    The sunlight at the middle and the high cloud, where the pack gives it (td_sun_at_height set and
    td_sun_mid, td_sun_high filled before the clouds are drawn): it has crossed less air than at the low
    cloud's base, so at sunset the cirrus is still pale gold when the cumulus are deep red.
*/
bool td_sun_at_height = false;
vec3 td_sun_mid = vec3(0.0), td_sun_high = vec3(0.0);

/*
    Sunlight scattered towards the viewer by a sample whose optical depth towards the light is od,
    local extinction sigma (per metre): single scattering through the Mie phase (td_mie_phase), and
    the light scattered many times after Wrenninge et al. (2013): each further order reaches deeper
    (its extinction 0.6 times the last's) and turns less forward (its asymmetry halved), so thick cloud sends back
    most of the sunlight it gets (bright white with the sun behind the viewer) and passes on only a
    dim, even glow through its core with the sun behind it. The light scattered many times builds
    up over the first optical depths in from the lit side (it is light that has already scattered
    once or more: none of it at the very surface; Bohren 1987), which leaves the rims and creases
    seen with the sun behind the viewer a little darker than the domes ("beer-powder", Schneider
    and Vos 2015), and leaves a cloud's edges against the sun lit by the single scattering's
    forward peak alone: a thin bright rim round a darker body (the silver lining).
*/
float td_sun_scatter_g(float od, float cos_view, float g0) {
    float sun = exp(-od) * td_mie_phase(cos_view);
    // (the orders' weights chosen so that a thick cloud seen with the sun behind the viewer sends back
    // as much as the earlier lobes did, about a third of a white Lambertian surface's radiance: the
    // few orders taken stand for all of them)
    float build = 1.0 - 0.5 * exp(-1.6 * od);
    // (each order's extinction 0.6, 0.36, 0.22 of the single scattering's: deep in a heap's shadow the
    // diffused sunlight has mostly leaked out of the cloud's sides, which a slab's halving per order
    // (0.5, 0.25, 0.125) ignores: it lit a congestus' shaded flank and its creases nearly as brightly as
    // the sky beside them, where photographs show them a slate blue-grey, darker than the sky, lit
    // mostly by the sky itself)
    float a = 0.6, b = 0.9, g = g0;
    for (int o = 1; o < 4; o++) {
        float ph = 0.8 * td_hg(cos_view, g) + 0.2 * td_hg(cos_view, -0.3 * g);
        sun += b * exp(-od * a) * ph * build;
        a *= 0.6;
        b *= 0.9;
        g *= 0.5;
    }
    return sun;
}

// (g0: the first further order's asymmetry, 0.6 in a heap; less in a thin sheet, whose light leaves it
// after a few scatterings spread over a wider cone)
float td_sun_scatter(float od, float sigma, float cos_view) {
    return td_sun_scatter_g(od, cos_view, 0.6);
}

/*
    Sunlight (per unit irradiance, per steradian) a cloud sample sends towards the viewer, whose
    optical depth towards the light is od, calibrated against radiative transfer (clouds-v4; the
    orders above, kept for packs that call them, send back only about a third of it):
      - single scattering through the droplets' phase (td_mie_phase: the silver lining, the glory);
      - the diffusely reflected light: a thick cloud reflects about as a white surface does, its
        reflection function R = pi L / (mu0 E) near 1 at every angle (Kokhanovsky 2004's asymptotic
        formula for non-absorbing semi-infinite clouds: R = (A + B (mu + mu0) + C mu mu0 + p) /
        (4 (mu + mu0)), A 1.247, B 1.186, C 5.157); an isotropic source 4.0 / 4 pi exp(-2 od) gives
        it when integrated into a slab, within a factor 1.07 at the median geometry;
      - the diffusely transmitted light, which lights a cloud's base and its sides turned from the sun
        and the underside of a deck: two-stream (asymmetry 0.85), the downward diffuse flux at optical
        depth od of the light's path, 1 / (1 + 0.75 (1 - g) od) - exp(-od) (Bohren 1987), weighted
        0.75 / pi and towards the forward hemisphere (0.43 seen with the light behind the viewer), so
        that a slab od 6 to 48 thick transmits Kokhanovsky's t K(mu) K(mu0) within a factor 0.85 at the
        median geometry. leak (0..1) cuts it where the light escapes a heap's sides (3D) before it
        diffuses through, and od_t is the depth it diffuses through (a heap: no more than from the
        nearest sunlit face, about its radius).
    Fitted over mu, mu0 0.2..1 and every azimuth: rms error a factor 1.65 (reflection) and 1.8
    (transmission), from the surface's orientation, which a sample does not know; the earlier
    orders were a factor 2.6 off and 3 to 4 too dark with the light high on a face.
*/
float td_cloud_light(float od, float od_t, float cos_view, float leak) {
    float single = exp(-od) * td_mie_phase(cos_view);
    float refl = 4.0 * TD_ISO * exp(-2.0 * od);
    float fwd = mix(0.43, 1.0, td_saturate(0.5 + 0.5 * cos_view));
    float trans = 0.2387 * max(1.0 / (1.0 + 0.1125 * od_t) - exp(-od_t), 0.0) * fwd * leak;
    return single + refl + trans;
}

// How near what td_render_clouds drew on this ray is (1 / blocks, 0: nothing): how much it moves in the picture as the viewer does.
// The nearer cloud counts for more, by its nearness cubed: at a heap's soft rim before a storm the plain mean lay between the
// two, and carried along at every speed from one to the other the rim's white was drawn out behind the heap in streaks.
float td_nearness = 0.0, td_near_w = 0.0;

// Adds a stretch of cloud (light scattered inside it, its transmittance) to what lies in front.
void td_add(inout TdClouds r, inout float weight, inout float weighted, vec3 scattering, float transmittance, float t) {
    float hit = r.transmittance * (1.0 - transmittance);
    r.scattering += r.transmittance * scattering;
    weighted += hit * t;
    float near = 1000.0 / max(t, 1.0), near_w = hit * near * near * near;
    td_nearness += near_w * near;
    td_near_w += near_w;
    weight += hit;
    r.transmittance *= transmittance;
}

// Set by a pack that lays its own air (Rayleigh and Mie scattering along the ray) over the clouds: only the haze
// beyond that is added here, a third of it (both in full hid every cloud past some 16 km in a pale band
// over the horizon, on days when cumulus stand sharp to 60 km and more).
float td_haze_share = 1.0;

// Haze between the viewer and something metres away: its share of the light that arrives.
float td_haze(float metres) {
    float humid = uWeatherActive > 0.5 ? td_saturate(uWeatherHere.w) : 0.6;
    return 1.0 - exp(-td_haze_share * td_air_metres(metres) / mix(80000.0, 30000.0, humid));
}

// The same for something dh metres above the viewer: the line of sight to it climbs out of the
// haze, which thins with height (scale height 1.5 km), so a far storm's top stands out clear
// above its hazy foot.
float td_haze(float metres, float dh) {
    float humid = uWeatherActive > 0.5 ? td_saturate(uWeatherHere.w) : 0.6;
    float x = max(dh, 0.0) / 1500.0;
    float f = x > 1e-3 ? (1.0 - exp(-x)) / x : 1.0;     // the mean density along the slant
    return 1.0 - exp(-td_haze_share * td_air_metres(metres) * f / mix(80000.0, 30000.0, humid));
}

// --- lightning ------------------------------------------------------------------------------

const vec3 TD_FLASH_COLOR = vec3(0.75, 0.8, 1.0) * 60.0;

// Distance (blocks) from p to flash i's light (a point; a ground flash's channel; a cloud-to-cloud
// discharge's run), its brightness and how far its light spreads in cloud (blocks).
float td_flash_dist(int i, vec3 p, out float intensity, out float spread) {
    vec4 a = texelFetch(uLightningTex, ivec2(i, 0), 0);
    vec4 b = texelFetch(uLightningTex, ivec2(i, 1), 0);
    intensity = a.w;
    spread = max(b.w, 1.0);
    vec3 s0 = a.xyz;
    if (b.x > 0.5 && b.x < 1.5) s0 = vec3(a.x, b.y, a.z);
    else if (b.x > 1.5) s0 = vec3(b.y, a.y, b.z);
    vec3 d = a.xyz - s0;
    float l2 = dot(d, d);
    float t = l2 > 1e-6 ? clamp(dot(p - s0, d) / l2, 0.0, 1.0) : 0.0;
    return length(p - (s0 + d * t));
}

/*
    Light of the lightning reaching p (world blocks) in cloud of the given density (x 4 pi, in the
    units of td_render_clouds' light): inside the cloud it diffuses some kilometres (exp(-r / 2.5 km),
    dimmer at the cloud's thin edges), and out in the open it falls off as from a point; so a flash
    lights its own cloud from within and the clouds around it, and storms far off glow at night.
    Without the flashes texture, the single flash of uLightningFlashPos, as before.
*/
vec3 td_flash_light(vec3 p, float density) {
    float mpb = td_mpb();
    int n = int(uLightningCount + 0.5);
    if (n <= 0) {
        if (uLightningFlashIntensity <= 0.0) return vec3(0.0);
        return TD_FLASH_COLOR * uLightningFlashIntensity * exp(-length((p - uLightningFlashPos) * mpb) / 3500.0);
    }
    float inside = smoothstep(0.0, 0.3, density);
    float e = 0.0;
    for (int i = 0; i < 16; i++) {
        if (i >= n) break;
        float I, spread;
        float r = td_flash_dist(i, p, I, spread) * mpb;
        if (r > 40000.0 || I <= 0.0) continue;
        e += I * (exp(-r / (spread * mpb)) * mix(0.35, 1.0, inside) + 0.25 * 1.44e6 / (1.44e6 + r * r));
    }
    return TD_FLASH_COLOR * e;
}

#endif

// How much the flashes now light the land around the player (add to a pack's sky ambient light).
vec3 td_flash_ambient() {
    if (uWeatherActive < 0.5 || uLightningCount < 0.5) return vec3(0.0);
    return vec3(0.75, 0.8, 1.0) * 1.5 * uLightningAmbient;
}

#if !defined TD_NO_CLOUD_DRAWING     // (as far as td_march)
/*
    The glow on the sky of flashes too far for the clouds to be marched (beyond reach blocks): a
    patch of light low over the horizon where the storm is, as wide as its lit cloud and fading
    above its height, dimmed by the haze between. Only on the sky (max_distance < 0). Flat ground.
    depth: the glow's brightness-weighted distance along the ray (blocks), 1e7 without any glow
    (for the pack's aerial perspective, which would otherwise dim it by the whole atmosphere).
*/
vec3 td_lightning_sky(vec3 origin, vec3 dir, float max_distance, float reach, out float depth) {
    depth = 1e7;
    int n = int(uLightningCount + 0.5);
    if (n <= 0 || max_distance >= 0.0) return vec3(0.0);
    float mpb = td_mpb();
    float hl = length(dir.xz);
    if (hl < 1e-4) return vec3(0.0);
    vec2 hd = dir.xz / hl;
    float elev = atan(dir.y, hl);
    float g = 0.0, gd = 0.0;
    for (int i = 0; i < 16; i++) {
        if (i >= n) break;
        vec4 a = texelFetch(uLightningTex, ivec2(i, 0), 0);
        vec2 dxz = a.xz - origin.xz;
        float d = length(dxz);
        float beyond = smoothstep(0.85 * reach, reach, d);
        if (beyond <= 0.0 || a.w <= 0.0) continue;
        float dm = d * mpb;
        float az = acos(clamp(dot(hd, dxz / d), -1.0, 1.0));
        float sigma = atan(5000.0 / dm) + 0.035;
        float dh = (a.y - origin.y) * mpb;
        float ef = atan(dh, dm);
        float shape = exp(-(az * az) / (sigma * sigma)) * exp(-max(elev - ef, 0.0) / 0.08);
        float gi = a.w * shape * beyond * (1.0 - td_haze(dm, max(dh, 0.0)));
        g += gi;
        gd += gi * d / hl;
    }
    if (g > 0.0) depth = gd / g;
    return TD_FLASH_COLOR * TD_ISO * 0.4 * g;
}

// --- rain curtains far away -------------------------------------------------------------------

struct TdCurtain {
    vec3 scattering;
    float transmittance;
    float depth;          // (blocks)
};

/*
    Rain and snow under far clouds, out to reach blocks (horizontal) and never past max_distance
    (the terrain, Distant Horizons' included): from 8 km on (blending in to 15 km, where the 3D
    shafts fade out) to the edge of the clouds. The ray is followed through the air between the sea
    and the cloud base in 24 steps, longer with distance; each reads the grid's rain (B) once, where
    the rain falling through that height left the cloud (slanted downwind by the fall speed: 6.5 m/s
    rain, 1.2 m/s snow). Its rate (mm/h, as the grid maps it: 8 B^2) gives the visibility (rain:
    V = 11 km R^-0.63; snow a quarter of it) and the extinction 3.9 / V. Light rain evaporates
    before the ground (virga). Lit by the sky (dimmer under thick cloud), the sun from the side and
    the flashes, faded into the haze like the clouds.
*/
TdCurtain td_rain_curtains(vec3 origin, vec3 dir, float max_distance, float reach, vec3 light_dir, vec3 light_color,
                           vec3 sky, vec3 haze, float day, float dither) {
    TdCurtain c = TdCurtain(vec3(0.0), 1.0, 1e7);
    if (!td_active()) return c;
    float mpb = td_mpb();
    float hor = length(dir.xz);
    if (hor < 1e-3) return c;
    float base_y = uCloudBaseAltitudeY, lo_y = uSeaLevelY - 16.0;
    float t0 = 8000.0 / mpb / hor, t1 = reach / hor;
    if (max_distance >= 0.0) t1 = min(t1, max_distance);
    vec2 in_rain = td_between(origin, dir, lo_y, base_y);   // (the ground and the clouds curve away with distance)
    t0 = max(t0, in_rain.x);
    t1 = min(t1, in_rain.y);
    if (t1 <= t0 * 1.001) return c;
    const int N = 24;
    float k = log(t1 / t0);
    float base_m = td_base_m(), eye_m = td_alt(origin.y);
    float height = max(base_m, 300.0);
    float vfall = mix(1.2, 6.5, td_lstep(-1.0, 2.0, uWeatherHere.z));
    vec2 wind = uWindVector;
    float weight = 0.0, weighted = 0.0;
    float prev = t0;
    for (int i = 0; i < N; i++) {
        if (c.transmittance < 0.02) break;
        float tb = t0 * exp(k * float(i + 1) / float(N));
        float tm = mix(prev, tb, dither);
        float seg = tb - prev;
        prev = tb;
        vec3 p = origin + dir * tm;
        p.y += td_curve(tm * hor);
        float hm = td_alt(p.y);
        float below = max(base_m - hm, 0.0);
        // where the rain at this height left the cloud
        vec2 slant = wind * min(below / vfall, 3000.0 / max(length(wind), 0.1)) / mpb;
        vec4 w = td_sample(p.xz - slant);
        if (w.b < 0.03) continue;
        float metres = tm * mpb;
        float rate = 8.0 * w.b * w.b;
        float celsius = td_celsius(w);
        float snow = 1.0 - td_lstep(-1.0, 2.0, celsius);
        float vis = 11000.0 * pow(max(rate, 0.05), -0.63) * mix(1.0, 0.25, snow);
        float sigma = 3.9 / vis;
        float reach_m = mix(0.35, 1.25, smoothstep(0.05, 0.45, w.b)) * height;
        float fall = 1.0 - smoothstep(0.55 * reach_m, reach_m, below);
        float streak = metres < 40000.0 ? mix(0.6 + 0.8 * td_noise2((p.xz * mpb) / 1800.0, 5), 1.0, smoothstep(25000.0, 40000.0, metres)) : 1.0;
        float tau = sigma * seg * mpb * fall * streak * smoothstep(8000.0, 15000.0, metres);
        if (tau < 1e-4) continue;
        float step_t = exp(-tau);
        float dim = mix(1.0, 0.3, w.r);
        vec3 s = sky * TD_ISO * dim
               + light_color * day * max(light_dir.y, 0.0) * 0.3 * TD_ISO * (1.0 - 0.7 * w.r)
               + td_flash_light(p, 0.5) * TD_ISO;
        s *= mix(0.55, 0.8, snow);
        s = mix(s, haze * TD_ISO, td_haze(metres, hm - eye_m));
        float hit = c.transmittance * (1.0 - step_t);
        c.scattering += c.transmittance * s * (1.0 - step_t);
        weighted += hit * tm;
        weight += hit;
        c.transmittance *= step_t;
    }
    if (weight > 0.0) c.depth = weighted / weight;
    return c;
}

// (how far over the layer's base the ray is at t, metres: 0 at most)
float td_under_mid(vec3 origin, vec3 dir, float t) {
    return clamp(td_alt(origin.y + dir.y * t + td_curve(t * length(dir.xz))) - td_mid_base_m(), -TD_MID_VIRGA, 0.0);
}

// One stretch of the middle layer along the ray, t0 to t1, in steps; virga: the fall streaks
// under it (thin ice, lit without a light march).
void td_mid_seg(inout TdClouds r, inout float weight, inout float weighted, vec3 origin, vec3 dir,
                float t0, float t1, TdLight L, float dither, int steps, float detail, bool virga) {
    float mpb = td_mpb();
    float dt = (t1 - t0) / float(steps);
    // (the cirrus' shade on the layer changes over kilometres: reckoned again every 1.5 km along the ray)
    vec2 up = vec2(1.0, 0.0);
    float up_at = -1e9;
    td_mid_sun = L.dir;
    td_mid_from = -clamp(4.0 * dir.y, -1.0, 1.0);
    td_mid_dz = abs(dir.y) * dt * mpb;
    // (fall streaks fade downwards: each of their samples stands for as much of the ice as the others, not for as long a way:
    // evenly spread, one in four met nearly all of it, and the streaks were grain)
    float z0 = td_under_mid(origin, dir, t0), z1 = td_under_mid(origin, dir, t1), f0 = exp(z0 / TD_VIRGA_M), f1 = exp(z1 / TD_VIRGA_M), dt_all = t1 - t0;
    bool fall = virga && abs(z1 - z0) > 50.0;
    for (int i = 0; i < 32; i++) {
        if (i >= steps || r.transmittance < 0.02) break;
        float t = t0 + (float(i) + dither) * dt;
        if (fall) {
            vec3 at = (log(mix(vec3(f0), vec3(f1), (vec3(0.0, dither, 1.0) + float(i)) / float(steps))) * TD_VIRGA_M - z0) / (z1 - z0);
            t = t0 + at.y * dt_all;
            dt = (at.z - at.x) * dt_all;
            td_mid_dq = dir.xz * dt * mpb;
            td_mid_dv = dir.y * dt * mpb;
        }
        vec3 p = origin + dir * t;
        p.y += td_curve(t * length(dir.xz));
        vec4 l = td_layers(p.xz);
        if (l.g < (virga ? 0.05 : 0.01)) continue;
        vec4 w = td_sample(p.xz);
        float metres = t * mpb;
        td_lod = clamp(log2(metres / 9000.0), 0.0, 3.0);
        vec2 q = (p.xz - uCloudDriftMidXZ) * mpb;
        float hm = td_alt(p.y);
        float saved_view = td_view_m;
        // the sample itself (j -1), then its light: two samples up towards the light, within the layer
        // (all from one call: a compiler copies the whole of td_mid_cloud in wherever it is called)
        float d = 0.0, od = 0.0, sigma = 0.0, step_t = 1.0, seg = 150.0;
        float k = 0.0, ice = 0.0, lit = 1.0, sheet_k = 0.0;
        for (int j = -1; j < 2; j++) {
            vec3 ps = j < 0 ? p : p + L.dir * ((float(j) + 0.5) * seg / mpb);
            // (the light sees the elements at a few times the pixel)
            td_view_m = j < 0 ? metres : 4.0 * metres;
            td_mid_coarse = j >= 0;
            float ds = td_mid_cloud(j < 0 ? q : (ps.xz - uCloudDriftMidXZ) * mpb, ps.xz * mpb, j < 0 ? hm : td_alt(ps.y), w, l,
                                    j < 0 && metres < 30000.0 ? detail : 0.0);
            if (j >= 0) {
                od += ds * td_mid_k * seg;
                seg *= 3.0;
                continue;
            }
            d = ds;
            if (d < 1e-3) break;
            // (thinning out over the last part of what is drawn: no edge level along the horizon)
            d *= smoothstep(1.0, 0.55, t * length(dir.xz) / td_far_reach());
            k = td_mid_k;
            ice = td_mid_ice;
            lit = td_mid_lit;
            sheet_k = td_mid_sheet;
            sigma = d * k;
            step_t = exp(-sigma * dt * mpb);
            if (virga) break;
            // (elements of altocumulus: td_mid_cloud has it)
            if (td_mid_od >= 0.0) { od = td_mid_od; break; }
            if (sheet_k > 0.9) {
                // (an altostratus' sheet is even over the few hundred metres the light crosses: its depth
                // towards the light is the sample's own density up to the sheet's top, no samples needed;
                // the two light samples through it were most of its cost)
                float zs = hm - td_mid_base_m();
                // (the whole slant path to the top, up to 6 km: cut at 600 m, a sheet under a low sun was
                // lit as by a sun some times less dimmed than it is, and glowed round it; clouds-v4)
                od = sigma * min(max(0.85 * TD_MID_THICK - zs, 0.0) / max(L.dir.y, 0.1), 6000.0);
                break;
            }
        }
        td_mid_coarse = false;
        if (d < 1e-3) { td_view_m = saved_view; continue; }
        td_view_m = saved_view;
        vec3 sun = td_sun_at_height ? td_sun_mid : L.color * (L.tint ? td_sun_tint(L.dir.y, hm) : vec3(1.0));
        // (elements side by side shade each other the more, the more of the sky they fill)
        sun *= mix(1.0, td_grazing(L.dir.y), (1.0 - sheet_k) * td_saturate(l.g * 1.2));
        float above = 1.0 - 0.4 * td_saturate((hm - td_mid_base_m()) / TD_MID_THICK);
        // (the cirrus above shades it: less straight sunlight, some of it passed on scattered)
        if (abs(t - up_at) * mpb > 1500.0) { up = td_high_shade(p, L.dir); up_at = t; }
        // droplets (altocumulus) or ice (altostratus, glaciated elements, their fall streaks): the
        // single scattering through the one's phase or the other's, the rest the same
        // (a thin sheet scatters light many times less than a thick cloud: most escapes it first. Its
        // orders past the first scaled by its reflectance against a thick cloud's, two-stream:
        // R = 0.75 (1 - g) tau / (1 + 0.75 (1 - g) tau), g 0.75, tau its optical depth straight
        // through; an altocumulus' element counts as thick)
        float single = exp(-od) * td_mie_phase(L.cos_view);
        float tl = sigma * mix(250.0, 1400.0, sheet_k) * (virga ? 0.3 : 1.0);
        // (the light an altostratus passes on towards the viewer under it is diffused over a wide cone,
        // not a second sun: ground glass, a watery disc in an even grey glow (its orders' asymmetry
        // 0.3, not a heap's 0.6, which left a white blaze some 30 degrees across round the sun))
        // (seen from under the sheet, the light it passes on is its diffuse transmission: of a sheet of
        // optical depth 2 to 6 about a third of the sunlight spread over the whole sky below it
        // (two-stream, Bohren 1987), some 0.06 of the sun's irradiance in radiance, a quarter of a sunlit
        // heap's face, a grey; summed as though every sample passed its forward light on unscattered,
        // the orders made the sheet nearly as white as a cumulus' top)
        // (clouds-v4: the same light as the low cloud's, td_cloud_light, whose diffuse transmission is the
        // two-stream one: a thin sheet passes on its diffused light as a grey glow, not a blaze; its
        // reflection is a thin sheet's, R = 0.75 (1 - g) tau / (1 + 0.75 (1 - g) tau), g 0.75, of a thick
        // cloud's, tau its optical depth straight through; an element of altocumulus counts as thick)
        float thin = mix(1.0, 1.25 * 0.1875 * tl / (1.0 + 0.1875 * tl), max(sheet_k, virga ? 1.0 : 0.0));
        // (a sheet's diffuse light is fed by the sunlight crossing its top, E mu0 per area, not by the sun
        // falling full on a heap's face: under a low sun the light it passes on is fainter, as the
        // asymptotic transmission t K(mu) K(mu0) mu0 / pi (Kokhanovsky 2004) has it, here about 1.1 mu0 of a
        // heap's; without it an altostratus with the sun 20 degrees up glowed 3 times too bright)
        float flux = mix(1.0, 0.55 * min(1.1 * td_mu0(L.dir.y), 1.0), sheet_k);
        // (from the side towards the sun to the side away from it over some tens of degrees: at once, the change stood in the
        // sky as a straight edge a quarter circle from the sun)
        float ms = single + (td_cloud_light(od, od, L.cos_view, 1.0) - single) * mix(1.0, thin, smoothstep(0.5, -0.4, L.cos_view)) * flux;
        vec3 sc = vec3(ms) + (td_ice_phase(L.cos_view, 0.05) - td_mie_phase(L.cos_view)) * (exp(-od) * ice);
        vec3 s = sun * (max(sc, 0.0) * lit * up.x + up.y * TD_ISO * 0.7) * L.day
               + L.sky * TD_ISO * (0.55 + 0.45 * (1.0 - above)) * mix(0.75, 1.0, lit);
        s += td_flash_light(p, d) * TD_ISO;
        s *= 0.96;
        s = mix(s, L.haze * TD_ISO, td_haze(metres, hm - td_alt(origin.y)));
        td_add(r, weight, weighted, s * (1.0 - step_t), step_t, t);
    }
    td_mid_dz = 0.0;
}

// The middle layer between t0 and t1 along the ray (its fall streaks under it included), marched in
// its own steps: the layer itself in `steps`, the streaks in a third as many.
void td_march_mid(inout TdClouds r, inout float weight, inout float weighted, vec3 origin, vec3 dir,
                  float t0, float t1, TdLight L, float dither, int steps, float detail) {
    int vs = max(3, steps / 3);
    float base = td_mid_base_m();
    vec4 la = td_layers((origin + dir * t0).xz), wa = td_sample((origin + dir * t0).xz), air = td_air();
    vec4 lb = td_layers((origin + dir * t1).xz);
    float hi = max(la.g, lb.g);
    // (cold enough for ice at all? td_mid_cloud's ice)
    bool cold = min(td_celsius(wa), td_celsius(td_sample((origin + dir * t1).xz))) - 0.0065 * (base + 300.0 - max(td_base_m() - 1000.0, 0.0)) < -7.0;
    bool sheet = hi > 0.58 || (wa.b > 0.2 && hi > 0.1);
    bool upper = sheet || air.z < 2.2;
    int low = sheet ? max(3, steps / 3) : max(6, steps);
    bool rising = td_alt(origin.y) < base;
    // (the fall streaks; the altocumulus' elements, which lie in the lowest 330 m, crossed in steps of their own; above
    // them only where a sheet or billows stand; the other way round from above)
    for (int k = 0; k < 3; k++) {
        int part = rising ? k : 2 - k;
        vec2 ab = td_between(origin, dir, td_y(part == 0 ? base - TD_MID_VIRGA : (part == 1 ? base : base + 330.0)),
                             td_y(part == 0 ? base : (part == 1 ? base + 330.0 : base + TD_MID_THICK)));
        ab = clamp(ab, t0, t1);
        // (elements thin as they are need fewer steps on a short way through them)
        int some = sheet ? low : max(4, int(float(low) * mix(0.42, 0.8, smoothstep(600.0, 1600.0, (ab.y - ab.x) * td_mpb()))));
        if (ab.y > ab.x && (part == 1 || (part == 0 ? cold : upper))) {
            // (their slices begin nearly where the layer does: moved by a whole one from pixel to pixel, each pixel saw another part
            // of the rims a hundred metres on, and the clouds were grainy until enough frames had been averaged. From close by, or
            // through the layer at so flat a slant that each slice meets other elements, the slices themselves would show as stripes)
            float apart = (ab.y - ab.x) / float(some) * length(dir.xz) * td_mpb();
            float loose = part == 1 ? mix(1.0, 0.25, smoothstep(1000.0, 3000.0, ab.x * td_mpb()) * smoothstep(500.0, 150.0, apart)) : 1.0;
            td_mid_seg(r, weight, weighted, origin, dir, ab.x, ab.y, L, 0.5 + loose * (dither - 0.5),
                       part == 0 ? vs : (part == 1 ? some : steps), detail, part == 0);
        }
    }
}

// The high cloud where the ray crosses its height (at t): thin ice, lit by the sun from any side.
void td_add_high(inout TdClouds r, inout float weight, inout float weighted, vec3 origin, vec3 dir, float t,
                 TdLight L) {
    float mpb = td_mpb();
    vec3 p = origin + dir * t;
    vec4 l = td_layers(p.xz);
    if (l.b < 0.01) return;
    td_lod = clamp(log2(t * mpb / 20000.0), 0.0, 3.0);
    // (a pixel's footprint there, along the slant)
    td_high_px = td_px_rad * t * mpb / max(abs(dir.y), 0.05);
    vec2 hc = td_high_cloud((p.xz - uCloudDriftHighXZ) * mpb, l);
    td_high_px = 0.0;
    if (hc.x < 1e-3) return;
    // seen at a slant, more of it lies along the ray (a slab, so not without bound)
    float tau = hc.x / max(abs(dir.y), 0.08) * smoothstep(1.0, 0.55, t * length(dir.xz) / td_far_reach());
    float trans = exp(-tau);
    float hm = td_alt(p.y);
    vec3 sun = td_sun_at_height ? td_sun_high : L.color * (L.tint ? td_sun_tint(L.dir.y, hm) : vec3(1.0));
    // (the sunlight dims on its own slant way through the layer, the mean over its depth of exp(-0.4 od);
    // from a sun near the horizon little of it gets far into a veil)
    float in_od = 0.4 * hc.x / td_mu0(L.dir.y);
    sun *= in_od > 1e-3 ? (1.0 - exp(-in_od)) / in_od : 1.0;
    // ice crystals (td_ice_phase): a narrow forward peak (the aureole round the sun, whose disc shows
    // through), a weaker broad lobe than droplets', and the 22 and 46 degree halos in a veil of
    // cirrostratus (its smooth crystals); the light scattered more than once (tau about 1 at most)
    // a little, nearly evenly
    // (and what rough crystals scatter to the side and the bright ground and cloud below send up: cirrus stands white
    // against the blue at any angle to the sun)
    vec3 phase = td_ice_phase(L.cos_view, hc.y) * exp(-0.15 * tau) + TD_ISO * (0.55 + 0.6 * (1.0 - exp(-tau))) * mix(1.0, 0.3, smoothstep(0.5, 0.9, l.b));
    vec3 s = sun * phase * L.day + L.sky * TD_ISO * 0.9;
    s = mix(s, L.haze * TD_ISO, td_haze(t * mpb, hm - td_alt(origin.y)));
    td_add(r, weight, weighted, s * (1.0 - trans), trans, t);
}

/*
    Raymarches the regional clouds from world position origin along dir (normalised), up to
    max_distance blocks (the terrain; negative for open sky) and never past the drawn world,
    which they fade into: every layer (low, towering, middle, high, wave clouds) and the rain
    shafts, each lit by the sun through the cloud above it, by the sky and by the ground.

    light_dir/light_color: the sun or the moon (light_color white for the sun when tint is on);
    sky_color: light from the sky; haze_color: the sky's in-scattered light along this ray, which
    the far cloud fades into (brighter and warmer towards a low sun; not one fixed sky colour)
    (all linear, x 4 pi, in the pack's units). steps: 24 to 128; light_steps 2 to 8; detail 0..1 (fine billows near the viewer).
    deep_only: as td_density; then the middle and high layers are left out as well.
*/
TdClouds td_render_clouds(vec3 origin, vec3 dir, float max_distance, vec3 light_dir, vec3 light_color,
                          vec3 sky_color, vec3 haze_color, float deep_only, float dither, int steps,
                          int light_steps, float detail, bool tint) {
    TdClouds r = TdClouds(vec3(0.0), 1.0, 1e7, 0.0);
    if (!td_active()) return r;
    float mpb = td_mpb();
    float lo = min(uSeaLevelY, uCloudBaseAltitudeY) - 64.0, hi = uCloudTopAltitudeY + 1000.0 / mpb;

    // the slab between the lowest rain and the highest anvil
    float t0 = 0.0, t1 = 1e8;
    if (abs(dir.y) > 1e-5) {
        float a = (lo - origin.y) / dir.y, b = (hi - origin.y) / dir.y;
        t0 = max(0.0, min(a, b));
        t1 = max(a, b);
    } else if (origin.y < lo || origin.y > hi) {
        return r;
    }
    float horizontal = length(dir.xz);
    bool layers = deep_only < 0.5;
    td_beyond = layers;
    td_sun = light_dir;
    float t_end = (layers ? td_far_reach() : td_cloud_reach()) / max(horizontal, 1e-3);
    if (max_distance >= 0.0) t_end = min(t_end, max_distance);
    t1 = min(t1, t_end);

    TdLight L;
    L.dir = light_dir;
    L.color = light_color;
    // (a cloud sees the whole sky, its pale horizon, the air below and the other clouds with it, not only the deep blue
    // high up that packs give: a shaded side is slate, not sky blue)
    L.sky = mix(sky_color, vec3(dot(sky_color, vec3(0.2126, 0.7152, 0.0722))), 0.55);
    // (the air under a thick deck is lit by the dimmed sky; under an overcast it is lit by the deck's
    // grey diffuse light, not the sun: the far cloud fades into a grey about a third of the deck's
    // underside (the overcast sky's horizon, CIE: L = Lz (1 + 2 sin el) / 3), not the clear sky's
    // bright blue-white, which drew a pale band of open sky along the horizon under every stratus deck)
    float oc = uWeatherActive > 0.5 ? smoothstep(0.6, 0.95, uWeatherHere.x) : 0.0;
    vec3 haze_oc = vec3(dot(haze_color, vec3(0.2126, 0.7152, 0.0722))) * 0.3;
    L.haze = mix(haze_color, haze_oc, oc) * mix(1.0, td_ambient_dim_here(), 0.5);
    L.tint = tint;
    L.cos_view = dot(dir, light_dir);
    // (a pack's light colour already fades through the atmosphere at the horizon: only cut it once
    // the sun has set, where the moon takes over)
    L.day = tint ? 1.0 : smoothstep(-0.045, 0.0, light_dir.y);

    // where the ray crosses the middle layer and the high cloud
    float m0 = 1e9, m1 = -1.0, th = 1e9;
    if (layers) {
        vec2 m = td_between(origin, dir, td_y(td_mid_base_m() - TD_MID_VIRGA), td_y(td_mid_base_m() + TD_MID_THICK));
        m0 = m.x;
        m1 = min(m.y, t_end);
        float hh = td_to_level(origin, dir, td_y(td_high_m()), false);
        if (hh > 0.0 && hh < t_end) th = hh;
    }
    bool mid_done = !(m1 > m0), high_done = th > 1e8;
    // (clouds set beyond 150 km: more steps, so the longer ray is not crossed in coarser ones)
    if (layers) steps = int(float(steps) * clamp(sqrt(uCloudOptions.y * mpb / 150000.0), 1.0, 1.42));
    int mid_steps = max(4, steps / 6);

    td_nearness = 0.0;
    td_near_w = 0.0;
    float weight = 0.0, weighted = 0.0;
    float base_m = td_base_m();
    // (the last fine sample's distance inside a heaped cloud's surface, where it was, and how far
    // along the ray the cloud has been taken in)
    float prev_sd = -1e4, prev_t = -1.0, done_t = 0.0;
    // (a heap on its own: its surface is found from its distances, by strides towards it and the crossing between
    // the last sample outside and the first inside, and it is taken in from there in stretches that grow, the
    // same for every dither: no grain, whatever the pack's frames before make of it)
    bool in_heap = false;
    float seg_a = 0.0, seg_l = 0.0;
    int refine = 0;

    // Coarse steps through clear air, growing with distance (the slab is crossed in about
    // `steps` of them); where one finds cloud the march backs up and goes on in fine steps of a
    // few pixels, so a cloud's surface is found sharply and lit from where it really is.
    float span_t = max(t1 - t0, 1e-3);
    float fine_min = 12.0 / mpb;
    float t = t0;
    bool fine = false, entered = false;
    float last_dt = 0.0;     // (the step that led here)
    int empty = 0;
    float hit_t = 0.0;
    float lit_od = -1.0;                    // the light of the last lit sample
    float facing = -9.0;                    // how squarely the storm's surface, where the ray entered it, faces the light
    float up_at = -1e9;                     // (and where the higher layers' shade on it was)
    vec2 up = vec2(1.0, 0.0);
    // (once little of what lies behind still shows, the rest of the cloud along the ray is taken
    // to send what the last sample sent: the deep inside costs no more light marches)
    vec3 last_s = vec3(0.0);
    bool lit_any = false;
    float eye_m = td_alt(origin.y);
    td_skip = true;
    td_low_steps = clamp(72.0 / float(steps), 1.0, 2.2);
    td_grid_p = vec3(1e9);
    for (int k = 0; k < 5; k++) td_free[k] = -1.0;
    td_last_q.z = -1.0;
    int max_iter = min(steps * 3, 400);
    {
        float c0 = 2.0 * sqrt(span_t * max(fine_min, 1e-3)) / float(steps);
        t += dither * max(c0, fine_min);
    }
    for (int i = 0; i <= 400; i++) {
        float coarse = max(2.0 * sqrt(span_t * max(t - t0, fine_min)) / float(steps), fine_min);
        float fine_dt = min(coarse, max(t * 0.0075, 1.6 * fine_min));
        float ta = t;
        // the middle and high layers, in their turn along the ray (those not reached, once it ends)
        bool last = i >= max_iter || t >= t1 || r.transmittance < 0.035;
        if (last && lit_any && r.transmittance < 0.035) {
            r.scattering += r.transmittance * last_s;
            r.transmittance = 0.0;
        }
        for (int k = 0; k < 2; k++) {
            if ((k == 0) == (th < m0)) {
                if (!high_done && (last || ta >= th)) {
                    if (r.transmittance > 0.01) td_add_high(r, weight, weighted, origin, dir, th, L);
                    high_done = true;
                }
            } else if (!mid_done && (last || ta >= m0)) {
                if (r.transmittance > 0.01) td_march_mid(r, weight, weighted, origin, dir, m0, m1, L, dither, mid_steps, detail);
                mid_done = true;
            }
        }
        if (last) break;

        vec3 p = origin + dir * ta;
        p.y += td_curve(ta * horizontal);
        float metres = ta * mpb;
        td_lod = clamp(log2(metres / 7000.0), 0.0, 3.0);
        td_view_m = metres;
        td_ray_m = metres;
        td_ray_d = vec3(dir.x, dir.y + metres * horizontal * horizontal / 6.371e6, dir.z);
        vec4 w = vec4(0.0), l = vec4(0.0);
        vec2 d = vec2(0.0);
        float near_detail = detail * (1.0 - smoothstep(25000.0, 70000.0, metres));
        // The view's sample (j -3), and where it finds cloud to light, those towards the light (-2 and -1 probe a storm's
        // slope): all from one call, for a compiler copies the whole of td_density_cell in wherever it is called, and
        // that took a second or two and half a gigabyte each time.
        float ins = 0.0, skyv = 0.0, over_m = 0.0, deck_k = 0.0, shell = 0.0, heap_r = 0.0, px_m = 0.0, celsius = 0.0,
            sigma = 0.0, dt = 0.0, len = 0.0, t_light = 0.0, sd = 0.0, step_t = 0.0, hm = 0.0, od = 0.0, seg = 0.0,
            along = 0.0, saved_lod = 0.0, grow = 0.0, lid = 0.0, lblur = 0.0, far_k = 0.0, probe = 0.0, probe_sd = 0.0;
        vec2 base_l = vec2(0.0);
        bool heap = false, raining = false, in_storm = false, storm_body = false, faint = false;
        vec3 pc = vec3(0.0);
        vec2 own_q = vec2(0.0);
        float own_z = 0.0;
        int merge = 0, detail_steps = 0;
        bool skip = false;
        td_far_detail = detail;     // (the coarse billows of big far clouds; not for the light)
        for (int j = -3; j < 8; j++) {
            bool seen = j == -3;
            float ld = near_detail;
            vec3 pl = p;
            if (!seen) {
                // (far off, a storm's slope and its volume tell it all)
                if (j >= (far_k >= 1.0 ? 0 : (storm_body ? min(light_steps, 4) : light_steps) - merge) || faint) break;
                // the first steps (a few hundred metres) see the billows, so the lobes shade each
                // other and the creases between them; the rest the coarse shapes
                ld = j < detail_steps ? near_detail : 0.0;
                pl = pc + L.dir * ((j < 0 ? float(j + 2) * probe : along + 0.5 * seg) / mpb);
                // (a long step stands for all the cloud along it: the shapes it sees are blurred to
                // about its length, so where it lands by a few metres more or less, or a cloud's edge
                // falls in it, changes little; sharp, they made the light flicker from pixel to pixel
                // into grain on every sunlit face; the light sees the shapes about twice as coarse as
                // the coarsest billows a pixel shows, so it lands on smooth shapes, not on lobes)
                td_view_m = j < 0 ? 1.4 * metres : max(lblur * metres + 300.0, 60.0 * lblur * seg);
                if (pl.y > lid) break;
            }
            vec4 wl, ll;
            vec2 dl = vec2(0.0);
            // (in a heap the light's way out is through its own volume: the rest of the sky is asked only by the last step,
            // the longest, for the clouds beyond)
            if (!seen && in_heap && deck_k <= 0.0 && abs(heap_r - td_own_s.z) < 1.0 && (storm_body || j < light_steps - merge - 1)) dl.x = td_own_cloud((pl - p) * mpb, own_q, own_z, ld);
            else dl = td_density_cell(pl, deep_only, ld, wl, ll);
            if (!seen) {
                if (j < 0) {
                    facing = clamp((probe_sd - td_cloud_sd) / probe, -1.0, 1.0);
                    probe_sd = td_cloud_sd;
                    continue;
                }
                od += td_extinction(dl, celsius) / mpb * seg;
                along += seg;
                seg *= grow;
                continue;
            }
            w = wl;
            l = ll;
            d = dl;
            td_far_detail = 0.0;
            own_q = td_heap_q;
            own_z = td_heap_z;
            ins = td_inscatter;
            skyv = td_sky_vis; over_m = td_over_m; deck_k = td_deck_k;
            base_l = td_base;
            shell = td_cloud_x;
            // (the heap the sample lies in, its radius (metres); -1 in a layer or out of any heap)
            heap_r = td_heap_on ? td_cloud_r : -1.0;
            heap = td_heap_on && !td_layered; raining = false;
            px_m = max(0.0019 * metres, 0.3);
            if (heap && !in_heap) {
                float sdh = td_cloud_sd;
                fine = false;
                if (sdh > 0.0 && d.x > 1e-3) {
                    float tc = ta;
                    if (prev_t >= 0.0 && prev_sd < 0.0) {
                        tc = prev_t + (ta - prev_t) * clamp(-prev_sd / max(sdh - prev_sd, 1e-3), 0.0, 1.0);
                        if (refine < 3 && min(sdh, (ta - tc) * mpb) > 1.5 * px_m + 2.0) { refine++; t = max(tc, prev_t + 1e-3); skip = true; break; }
                    }
                    refine = 0;
                    in_heap = true;
                    facing = -9.0;
                    seg_a = tc;
                    seg_l = max(12.0, 0.8 * px_m) / mpb;
                    t = seg_a + 0.5 * seg_l;
                    skip = true;
                    break;
                }
                prev_sd = min(sdh, 0.0);
                prev_t = ta;
                // (stride on: nearly as far as the nearest cloud is; below the base, up to it)
                // (the heaps' bounds are measured along the ray, their surfaces every way)
                // (at low quality a little further than the distance: a surface stepped through is found again, tc)
                float hm_top = td_alt(p.y) - td_alt(td_heap_top(w));
                float go = max(-(0.67 + 0.25 * td_low_steps) * sdh, max((heap_r > 5000.0 ? 3.5 : 2.5) * px_m, 10.0) * mix(1.0, td_low_steps, 0.7));
                if (dir.y > 0.01 && p.y < uCloudBaseAltitudeY - 2.0) go = max(go, 0.995 * (uCloudBaseAltitudeY - p.y) / td_ray_d.y * mpb);
                // (a ray that has used most of its steps strides longer: it must not run out in clear air and leave a hole)
                // (no further at once than what it could pass over unseen: rain near by, a storm's shelf cloud, higher tops)
                bool open = p.y < uCloudBaseAltitudeY ? metres > 15000.0 && td_storm_near > 12000.0 : hm_top > 1500.0;
                last_dt = min(go, open ? 9000.0 : 3000.0) * (1.0 + 3.0 * smoothstep(0.45, 0.9, float(i) / float(max_iter))) / mpb;
                // (through rain the strides are short enough to see its shafts, and take it in on the way; they start
                // anywhere, by the dither: its edges are soft)
                raining = d.y > 1e-3;
                if (raining) last_dt = min(last_dt, max(220.0, 0.05 * metres) * (0.65 + 0.35 * fract(dither + 0.618 * float(i))) / mpb);
                t += last_dt;
                if (t > t1 && dir.y > 0.01 && ta < t1) t = t1 + 1.0;
                if (!raining) { skip = true; break; }
            }
            if (in_heap && d.x < 1e-3) {
                in_heap = false;
                prev_sd = heap ? min(td_cloud_sd, -0.01) : -1e4;
                prev_t = heap ? ta : -1.0;
                t += max(heap ? -0.92 * td_cloud_sd : 0.0, max(2.0 * px_m, 9.0)) / mpb;
                skip = true;
                break;
            }
            if (!in_heap && !fine && d.x > 1e-3) {
                // cloud ahead: back up to the clear sample before and go on in fine steps
                fine = true;
                entered = false;
                empty = 0;
                hit_t = t;
                t = max(t0, t - max(coarse, last_dt) + dither * fine_dt);
                prev_t = -1.0;
                skip = true;
                break;
            }
            if (!in_heap && !raining && !fine && td_cloud_r > 0.05 * metres && shell * td_cloud_r > -0.3 * coarse * mpb) {
                // a small cloud within a step: go on in fine steps past it (a coarse step would hit
                // or miss it by chance, and its edges turn to salt)
                fine = true;
                entered = false;
                empty = 0;
                hit_t = t + coarse;
            }
            if (fine) {
                if (d.x > 1e-3) {
                    entered = true;
                    empty = 0;
                } else if (entered ? ++empty > 5 : t > hit_t + fine_dt) {
                    // out of the cloud again (or the wisp was missed): back to coarse steps
                    fine = false;
                }
            }
            celsius = td_celsius(w);
            sigma = td_extinction(d, celsius);          // per block
            // the step on: through a heaped cloud's surface (its lobes and fringe) a few pixels
            // long, so that each ray finds it where it is (no salt on the edges); inside dense
            // cloud as long as about one optical depth (little behind it shows anyway)
            dt = coarse;
            if (fine) {
                dt = fine_dt;
                if (entered && shell > -0.23 && shell < 0.38 && d.x < 0.6) dt = min(dt, max(ta * 0.0045, fine_min));
                else if (d.x >= 0.6) dt = max(dt, min(1.1 / max(sigma, 1e-6), 2.0 * dt));
            } else if (raining) {
                dt = last_dt;
            } else if (d.x + d.y < 1e-3 && w.g < 0.42 && td_alt(p.y) > td_alt(td_heap_top(w)) + 400.0 && abs(dir.y) > 0.02) {
                // (high over the tops here, with no storm near: no low cloud and no anvil can be this
                // high, so the steps lengthen: up to where the tops are, coming down, or twice as long
                // going up, where taller cloud further on is still found in time)
                if (td_anvils(p.xz).r < 0.01)
                    dt = dir.y < 0.0 ? clamp(0.85 * (td_alt(p.y) - td_alt(td_heap_top(w)) - 300.0) / (mpb * -dir.y), coarse, 4.0 * coarse) : 2.0 * coarse;
            }
            // how much of the ray the sample stands for: its step on, but where it is the first inside
            // a heaped cloud's surface, from where the ray crossed it (between it and the sample
            // before, from their distances to it), and where it is heading out, only as far as it
            // will cross it again: so each ray takes in the cloud from where its surface really is,
            // not from where its dithered samples happened to land (no salt on the edges)
            // (and the light is reckoned from just inside the surface, half a mean free path in, not
            // from wherever the first sample landed: lit surfaces without grain)
            len = dt; t_light = ta;
            sd = td_cloud_sd;
            if (fine && prev_t >= 0.0 && sd < 1e3 && prev_sd > -9e3 && d.x > 1e-3 && d.y < 1e-3) {
                float slope = (sd - prev_sd) / max(ta - prev_t, 1e-6);
                float start = prev_sd < 0.0 ? ta - (ta - prev_t) * max(sd, 0.0) / max(sd - prev_sd, 1e-3) : max(done_t, prev_t);
                float end = ta + (slope < 0.0 ? min(dt, max(sd, 0.0) / -slope) : dt);
                len = max(end - min(start, ta), 0.0);
                done_t = end;
                if (prev_sd < 0.0) t_light = min(start + 0.5 / max(sigma, 1e-6), end);
            } else if (d.x > 1e-3) {
                done_t = ta + dt;
            }
            if (in_heap) {
                // (each stretch about twice the last, none longer than an optical depth and a half or so)
                // (its light reckoned from where the ray is about one mean free path in, or half way if that is nearer: far off,
                // a stretch is longer than that, and its middle lay in the dark by more or less from pixel to pixel)
                len = seg_l;
                t_light = seg_a + min(0.5 * seg_l, 0.8 / max(sigma, 1e-6));
                seg_a += seg_l;
                seg_l = min(seg_l * 1.7, max(1.8 / max(sigma, 1e-6), 1.2 * px_m / mpb));
                t = seg_a + 0.5 * seg_l;
                fine = true;
                prev_t = -1.0;
            } else if (!raining) {
                prev_sd = sd;
                prev_t = fine ? ta : -1.0;
                t += dt;
                last_dt = dt;
            }
            if (d.x + d.y < 1e-3) { skip = true; break; }
            step_t = exp(-sigma * len);
            hm = td_alt(p.y);
            pc = p + dir * (t_light - ta);     // (where the light is reckoned from)

            // light from the sun through the cloud above, in growing steps (metres: 30, 66, 145, ... for six);
            // far away, where a pixel spans more than the first steps, they merge into fewer, longer
            // ones reaching about as far (each doubling of the distance from 6 km on drops one)
            od = 0.0; seg = 30.0; along = 0.0;
            saved_lod = td_lod;
            td_lod = max(td_lod, 1.0);
            // (and one more where little of what lies behind still shows through)
            merge = min(int(clamp(log2(metres / 6000.0) + 1.0, 0.0, 3.0)) + (r.transmittance < 0.3 ? 1 : 0),
                            max(light_steps - 2, 0));
            // (however few the steps, the last reaches some 1.5 km through a heap)
            // (in a storm the steps only cross what is near, and its volume tells the rest: td_storm_shade)
            in_storm = td_storm_r > 0.0 && layers && distance(p.xz, td_storm_c) * mpb < 1.1 * td_storm_reach && hm > base_m - 50.0;
            // (a cumulus standing in front of it shades itself as any other)
            storm_body = in_storm && (!in_heap || abs(heap_r - td_storm_reach) < 1.0);
            if (storm_body) merge = min(merge, 2);
            grow = storm_body ? 2.6 : pow(1550.0 / 30.0, 1.0 / float(max(light_steps - 1, 1)));
            seg *= pow(grow, float(merge));
            detail_steps = (light_steps >= 6 ? 3 : (light_steps >= 4 ? 2 : 1)) - merge;
            // (above the cloud tops here, with no anvil overhead, the light meets no more cloud)
            lid = w.g < 0.42 && p.y < td_heap_top(w) && td_storm_near > 8000.0 && td_storm_b.x < -9e3 && td_anvils(p.xz).r < 0.01 ? td_heap_top(w) + 250.0 / mpb : 1e9;
            // (a faint wisp in front of what was lit just before is lit as that was)
            faint = step_t > 0.97 && lit_od >= 0.0 && !in_heap;
            // (the light sees the billows at a few times the view's pixel: their finest octaves only shimmer)
            // (near by, three times the pixel: the lobes shade each other crisply; further off, where
            // they are a few pixels across, six times)
            lblur = mix(3.0, 6.0, smoothstep(16000.0, 30000.0, metres));
            td_view_m = lblur * metres + 300.0;
            td_light_march = true;
            td_storm_only = storm_body && in_heap;
            // (how squarely a storm's surface faces the light, from how much nearer the outside a point towards the light is
            // (the two samples before the first): a cloud's lit side is as bright as its slope towards the sun makes it, as a
            // white wall is, and far off the light's steps are too long to find the slope of a billow a few pixels wide)
            far_k = storm_body && in_heap ? smoothstep(4000.0, 14000.0, metres) : 0.0;
            probe = max(120.0, 3.5 * px_m); probe_sd = 0.0;
            if (far_k <= 0.0 || facing >= -8.0) j = -1;
        }
        if (skip) continue;
        td_light_march = false;
        td_storm_only = false;
        td_view_m = metres;
        if (in_storm && !faint) {
            // (light diffuses over a hundred metres and more inside so dense a cloud: far off, where the billows are a few
            // pixels, one does not stand black beside the other)
            od *= 1.0 - far_k;
            along = max(along, 220.0);
            od += td_storm_shade(pc, L.dir, along, max(td_tropo_m() - base_m, 1.0), light_steps < 5 ? 4 : 7) * TD_CLOUD_EXTINCTION * 1.5;
        }
        if (faint) od = lit_od;
        lit_od = od;
        td_lod = saved_lod;
        vec3 sun = L.color * (L.tint ? td_sun_tint(L.dir.y, hm) : vec3(1.0)) * L.day;
        // (in a heap the diffused light leaks out of its sides on the way through: in the diffusion
        // approximation the light in a column of radius R with open sides falls off as its fundamental
        // mode, exp(-2.405 d / R) over the distance d it has come in (2.405: the first zero of J0), so
        // the side of a tower turned from the sun, lit by the sky alone, is a slate grey darker than
        // the sky beside it, as 3D radiative transfer has it (Varnai and Davies 1999), not as light as a
        // deck's underside, which the plane-parallel two-stream would make it)
        float leak = heap_r > 0.0 ? exp(-2.405 * (od / TD_CLOUD_EXTINCTION) / max(heap_r, 50.0)) : 1.0;
        float sun_s = td_cloud_light(od, od, L.cos_view, leak) * ins;
        sun_s -= far_k * (0.98 - 1.1 * td_lstep(-0.35, 0.9, facing)) * 4.0 * TD_ISO * exp(-2.0 * od) * ins;

        // skylight: dimmed by the cloud overhead (storm bases and their rain are dark), and by the
        // cloud around the sample (its own shaded side sees half the sky, its inside less); the
        // ground lights the base a little (more over snow)
        float above = max(td_cloud_top(w) - p.y, 0.0) * mpb * w.r;
        float sky_t = heap_r > 0.0 ? 0.45 + 0.55 * exp(-above * 0.0004) : 0.15 + 0.85 * exp(-above * 0.0004);
        // (under a deck, the sky's light comes down through it as the sun's does: diffused, the
        // two-stream transmission of the cloud above, not the 15 % or more of the open sky's that
        // heaped cloud gets from the sky round it)
        // (not in the storm's own volume, which knows what lies over it: the grid's coarse cells left pale patches on it
        // where they put the top lower than it is)
        float deck = in_heap && abs(heap_r - td_storm_reach) < 1.0 ? 0.0 : smoothstep(0.6, 0.95, w.r);
        float t_deck = 1.0 / (1.0 + 0.1125 * above * TD_CLOUD_EXTINCTION);
        sun *= mix(1.0, td_grazing(L.dir.y), deck);
        sky_t = mix(sky_t, min(sky_t, 0.1 + sqrt(t_deck)), deck);
        float occ = 0.0;
        if (in_heap) {
            // (reckoned with the volume: td_sky_vis)
        } else {
            // (the cloud over the point, as td_density_cell reckoned it: no samples)
            occ = over_m * TD_CLOUD_EXTINCTION;
        }
        // (the sky's light through the cloud above: its two-stream diffuse transmission; a base sees
        // the sky only through the cloud, other points at least a third of it beside the cloud)
        float t_up = 1.0 / (1.0 + 0.1125 * occ);
        // (a storm's shaded side shows its billows by the little more or less of the sky each sees)
        if (storm_body && in_heap) {
            skyv = 1.15 * td_lstep(0.12, 1.0, skyv);
            // (and its sunlit side by how open each billow lies: the creases between them see less of the sunlit cloud round them)
            sun_s *= mix(0.6, 1.08, td_saturate(skyv));
        }
        if (in_heap) sky_t = mix(mix(1.0, sky_t, deck), 1.0, deck_k) * mix(0.08, 1.0, td_saturate(skyv));
        else sky_t *= mix(mix(0.35, 1.0, t_up), t_up, base_l.y) * mix(0.55, 1.0, ins) * skyv;
        float snow = 1.0 - td_lstep(-2.0, 1.0, celsius);
        // (the ground's light: a Lambertian ground of albedo 0.12 (0.5 under snow) lit by the sun, mu0
        // rho E / pi in radiance, which a cloud's base, seeing the whole ground, reflects as a thick
        // cloud does (R about 1); its sides, low down, see half of it)
        vec3 ground = L.color * (L.tint ? td_sun_tint(L.dir.y, 0.0) : vec3(1.0)) * max(L.dir.y, 0.0)
                    * (mix(0.12, 0.5, snow) + 0.3 * w.r * smoothstep(800.0, 4000.0, hm - base_m)) * 0.3183 * mix(0.5, 1.0, base_l.y) * max(1.0 - 0.5 * td_saturate((hm - base_m) / 5000.0), base_l.y);
        float rain_share = d.y / max(d.x + d.y, 1e-4);
        float albedo = mix(0.98, mix(0.9, 0.55, smoothstep(0.5, 0.85, w.g)), rain_share);
        // the middle and high layers above shade it (a deck of altostratus over heaps of cumulus
        // leaves them grey); they change over kilometres, so reckoned again only every few hundred
        // metres along the ray
        if (abs(ta - up_at) * mpb > max(300.0, 0.02 * metres)) {
            up = td_upper_shade(p, L.dir);
            up_at = ta;
        }
        // under a deck the sunlight comes down through it diffused: the two-stream transmission of the
        // cloud above (asymmetry 0.85: 1 / (1 + 0.75 tau (1 - g))), white, from all over the sky; the
        // light march reaches only a few kilometres and finds none of it under a deep deck, whose
        // underside it left black-blue. (The diffuse transmission's radiance, T mu0 E / pi, times
        // Kokhanovsky's K(mu) K(mu0), about 1.3 at these angles)
        // (pyranometers find about a quarter of the clear sky's light under a full deck of stratocumulus, a sixth under stratus
        // and rain cloud (Kasten and Czeplak 1980); the eye opens as it gets darker, a pack's exposure does not: the decks are
        // drawn as light as about the root of that, a dull grey, in the same order; the depth of the deck counts less so)
        // (the same under an altostratus that lies on it: the two are one deck)
        float up_t = max(up.x + up.y, 1e-3), through = 0.0;
        if (in_heap && deck_k > 0.0) through = deck_k * max(L.dir.y, 0.0) * 0.22 * skyv * ins;
        else if (deck > 0.0) through = deck * max(L.dir.y, 0.0) * 0.08 * pow(t_deck, 0.15) / up_t * ins;
        // (rain takes none of it away, it scatters it on: under a deck it is as grey as the deck, not black)
        through *= mix(1.0, 2.6, rain_share);
        sun_s = max(sun_s, through);
        ground *= mix(1.0, sqrt(t_deck), deck);
        vec3 s = sun * (sun_s * up.x + up.y * max(sky_t * TD_ISO, through)) + L.sky * (sky_t * TD_ISO) + ground * (L.day * (up.x + up.y) * base_l.x);
        // (what a point in a heap does not see of the sky is mostly the rest of the cloud: on the sunlit side sunlit
        // lobes, which fill the creases with white light; round on the other side they are as dark as it is)
        if (in_heap) s += sun * (up.x * (1.0 - td_saturate(skyv)) * 0.035 * exp(-0.03 * od));
        // lightning: the flash lights the cloud around it from within, the rain core most
        s += td_flash_light(p, d.x) * (TD_ISO * (1.0 + 0.3 * rain_share));
        s *= albedo;
        // far clouds fade into the haze of the sky (their tops, high in thin air, less; their dark
        // bases more: some kilometres off they are lifted towards the haze, not a band of ink)
        float hz = td_haze(metres, hm - eye_m);
        hz += (1.0 - hz) * base_l.y * 0.2 * smoothstep(4000.0, 20000.0, metres);
        s = mix(s, L.haze * TD_ISO, hz);

        r.ambient += r.transmittance * (1.0 - step_t) * sky_t * TD_ISO;
        td_add(r, weight, weighted, s * (1.0 - step_t), step_t, ta);
        last_s = s;
        lit_any = true;
    }
    if (weight > 0.0) r.depth = weighted / weight;
    td_nearness = td_near_w > 0.0 ? 0.001 * td_nearness / td_near_w : 0.0;
    td_ray_m = 0.0;
    td_skip = false;
    // rain curtains far off, in front of or behind the clouds along the ray
#if !defined TD_NO_CURTAINS
    {
        float reach = layers ? td_far_reach() : td_cloud_reach();
        TdCurtain rc = td_rain_curtains(origin, dir, max_distance, reach, light_dir, light_color, sky_color, haze_color,
                                        L.day, dither);
        if (rc.transmittance < 0.999) {
            bool front = weight <= 0.0 || rc.depth < r.depth;
            // (as far off as what fills the pixel, for the air laid over it: with a cloud's own distance for the rain before it
            // the air drew the outlines of clouds nobody can see through the rain)
            float rain_a = (1.0 - rc.transmittance) * (front ? 1.0 : r.transmittance);
            float cloud_a = weight > 0.0 ? (1.0 - r.transmittance) * (front ? rc.transmittance : 1.0) : 0.0;
            r.depth = (rain_a + cloud_a) / max(rain_a / max(rc.depth, 1.0) + cloud_a / max(r.depth, 1.0), 1e-12);
            if (front) r.scattering = rc.scattering + rc.transmittance * r.scattering;
            else r.scattering += r.transmittance * rc.scattering;
            r.transmittance *= rc.transmittance;
        }
        // and the glow of flashes beyond the clouds' reach, behind everything
        if (layers) {
            float glow_depth;
            vec3 glow = td_lightning_sky(origin, dir, max_distance, reach, glow_depth);
            r.scattering += r.transmittance * glow;
            // nothing else on this ray: its distance is the glow's (not the edge of the atmosphere)
            if (weight <= 0.0 && rc.transmittance >= 0.999 && dot(glow, vec3(1.0)) > 0.0) r.depth = glow_depth;
        }
    }
#endif
    td_beyond = false;
    td_sun = vec3(0.0);
    td_view_m = 0.0;
    return r;
}

#if !defined TD_NO_MARCH
/*
    The same, as earlier versions had it: the sun's colour as given, four light steps, fine detail.
    light_dir/light_color: the sun or the moon; sky_color: light from the sky (both linear, in the
    pack's units). steps: 24 to 64.
*/
TdClouds td_march(vec3 origin, vec3 dir, float max_distance, vec3 light_dir, vec3 light_color,
                  vec3 sky_color, float deep_only, float dither, int steps) {
    return td_render_clouds(origin, dir, max_distance, light_dir, light_color, sky_color, sky_color,
                            deep_only, dither, steps, 4, 1.0, false);
}
#endif
#endif


// --- colour that follows the temperature ---------------------------------------------------

/*
    Mild air (about 8 to 24 degC) leaves the picture as the pack draws it. In cold air the light
    turns slightly bluer and paler, shadows cooler, and the air clearer (less haze); in hot air it
    turns warmer, highlights bleach a little, the distance hazes and, in clear, dry midday sun,
    the air shimmers over the ground far off. All of it scales with uTempGrade.y, which the mod
    fades to 0 indoors, in caves and underwater.
*/

// How cold / hot the air reads, 0..1 each, times the strength.
float td_grade_cold() { return uTempGrade.y * (1.0 - smoothstep(-25.0, 2.0, uTempGrade.x)); }
float td_grade_hot() { return uTempGrade.y * smoothstep(28.0, 42.0, uTempGrade.x); }

// Planck's law at three wavelengths (red 610, green 550, blue 465 nm), for white balance.
vec3 td_planck_rgb(float kelvin) {
    const vec3 lambda = vec3(0.610, 0.550, 0.465);           // micrometres
    vec3 l5 = lambda * lambda * lambda * lambda * lambda;
    return 1.0 / (l5 * (exp(14388.0 / (lambda * kelvin)) - 1.0));
}

// Gains that light a 6500 K white scene as by a source of the given colour temperature (bluer
// above 6500 K, warmer below), at the same luminance.
vec3 td_white_balance_gains(float kelvin, vec3 lum_weights) {
    const vec3 white = vec3(0.32292, 0.36153, 0.39728);       // td_planck_rgb(6500.0)
    vec3 g = td_planck_rgb(kelvin) / white;
    return g / max(dot(g, lum_weights), 1e-4);
}

/*
    The grade, on linear colour (before tone mapping; middle grey about 0.18). lum_weights: the
    luminance weights of the colour space (Rec. 709: 0.2126, 0.7152, 0.0722). daylight: 1 by day,
    0 at night (the night is already blue: the cold shift is halved then and shadows are not
    cooled further, since at night nearly everything reads as shadow).
*/
vec3 td_temperature_grade(vec3 rgb, vec3 lum_weights, float daylight) {
    float cold = td_grade_cold(), hot = td_grade_hot();
    if (cold + hot < 1e-4) return rgb;
    daylight = clamp(daylight, 0.0, 1.0);
    float lum = dot(rgb, lum_weights);
    // white balance: about 7800 K light in deep cold (bluer, cooler still in shadow), 5500 K in heat
    float kelvin = 6500.0 + 1300.0 * cold * (0.5 + 0.5 * daylight) - 1000.0 * hot;
    float shadow = (1.0 - smoothstep(0.02, 0.35, lum)) * daylight;
    vec3 gains = td_white_balance_gains(kelvin, lum_weights);
    if (cold * shadow > 0.0) gains = mix(gains, td_white_balance_gains(kelvin + 900.0 * cold, lum_weights), shadow);
    rgb *= gains;
    // paler in the cold; bleached, slightly brighter highlights in the heat
    lum = dot(rgb, lum_weights);
    float high = smoothstep(0.3, 2.5, lum);
    float saturation = 1.0 - 0.15 * cold - 0.25 * hot * high;
    rgb = max(mix(vec3(lum), rgb, saturation), 0.0);
    return rgb * (1.0 + 0.06 * hot * high);
}

// Scale for the haze (aerosol) density: clearer in deep cold, hazier in heat; 1 in mild air.
float td_haze_scale() { return 1.0 - 0.45 * td_grade_cold() + 0.35 * td_grade_hot(); }

/*
    Heat shimmer: how far to shift where a pixel is read from (in uv), for a pixel at uv whose
    surface lies dist_blocks away (as drawn: blocks, not metres); 0 within about 12 blocks, growing
    to full by about 40 and stronger still far off, fading out over the last quarter of far_blocks
    (the render distance; 0: no limit), and 0 wherever uTempGrade.z is 0. Multiply by the pack's own
    midday-sun factor and by how grazing the view is (far ground near the horizon shimmers, ground
    seen from above barely). view_res: the screen in pixels. The waves repeat every 20 pi seconds,
    the period uTempGrade.w wraps at.
*/
vec2 td_heat_shimmer_offset(vec2 uv, float dist_blocks, float far_blocks, vec2 view_res) {
    float s = uTempGrade.z;
    if (s <= 0.0) return vec2(0.0);
    float mask = smoothstep(12.0, 40.0, dist_blocks);
    if (far_blocks > 0.0) mask *= 1.0 - smoothstep(0.75 * far_blocks, far_blocks, dist_blocks);
    if (mask <= 0.0) return vec2(0.0);
    float t = uTempGrade.w;
    vec2 p = uv * view_res * (1080.0 / max(view_res.y, 1.0));   // pixels at 1080p
    // cells of warm air rising and wobbling
    float w1 = sin(0.21 * p.y - 7.0 * t + 1.7 * sin(0.037 * p.x - 1.3 * t));
    float w2 = sin(0.53 * p.y - 0.071 * p.x - 11.0 * t);
    float a = s * mask * (0.7 + 0.5 * smoothstep(40.0, 160.0, dist_blocks));
    return vec2(0.25 * w2, w1 + 0.5 * w2) * a * (1.2 / 1080.0) * vec2(view_res.y / max(view_res.x, 1.0), 1.0);
}

// --- wind -----------------------------------------------------------------------------------

/*
    How a plant or leaf vertex at world position p sways in the wind (blocks). Use the same call
    in gbuffers_terrain and in the shadow pass, so the shadows move with the plants. It repeats
    every TD_WIND_REPEAT blocks in x and z: pass td_world_pos_wrapped(player-space position,
    TD_WIND_REPEAT), which is the true position for it and stays precise far from the origin.

    exposure: 0 sheltered .. 1 in the open, e.g. skylight squared, halved for leaves.
    tall_top: the top half of a two-block plant (bends further).

    The lean grows with the wind speed plus gusts and saturates in a gale; gust patches sweep
    across the land with the wind, and the flutter quickens as the wind rises.
*/
vec3 td_wind_displacement(vec3 p, float exposure, bool tall_top) {
    float speed = length(uWindVector) + uWindGust;
    vec2 dir = td_wind_dir();
    vec2 side = vec2(-dir.y, dir.x);

    float gust = td_noise2_wrap((p.xz - uWindOffsetXZ) / 18.0);
    gust = gust * gust * (3.0 - 2.0 * gust);

    float lean = 0.5 * (1.0 - exp(-speed / 11.0)) * (0.5 + 0.9 * gust);
    float amp = min(0.025 + 0.0045 * speed, 0.14) * (0.6 + 0.8 * gust);

    float ph = 6.2831853 * uWindPhase;
    // whole cycles every TD_WIND_REPEAT blocks in x and z (1005 and 829 of them, about 1.37 and 1.13
    // radians per block), so a position from td_world_pos_wrapped sways exactly as the true one
    const float td_wind_cycle = 6.2831853 / float(TD_WIND_REPEAT);
    float k = dot(p, vec3(1005.0 * td_wind_cycle, 0.71, 829.0 * td_wind_cycle));
    float along = sin(ph + k) + 0.5 * sin(2.0 * ph + 1.7 * k);
    float across = sin(3.0 * ph + 2.3 * k + 1.1) * 0.6;

    vec3 offset = vec3(dir.x, 0.0, dir.y) * (lean + amp * along) + vec3(side.x, 0.0, side.y) * (amp * across);
    offset.y = -0.35 * lean * lean - 0.2 * amp * abs(along);    // the top dips as it bends
    if (tall_top) offset *= 1.8;
    return offset * exposure;
}

// --- fog: the mist of rain and snow, and fog lying on the ground ----------------------------

// Fog lying on the ground at world (x, z): x its density 0..1, y its flat top (metres above sea
// level); x 0 where there is none. Fixed to the ground (uGroundFogTex, uGroundFogBox).
vec2 td_ground_fog(vec2 xz) {
    if (!td_active() || uGroundFogBox.z <= 0.0) return vec2(0.0, -1e4);
    vec2 uv = (xz - uGroundFogBox.xy) / uGroundFogBox.zw;
    vec2 f = textureLod(uGroundFogTex, clamp(uv, 0.0, 1.0), 0.0).rg;
    return vec2(f.r * td_edge_fade(uv), f.g * 6000.0 - 500.0);
}

/*
    Extinction (per metre) of the mist of falling rain and snow at world p, `metres` along the view
    ray from the eye, below the cloud base: visibility V = 11 km R^-0.63 (R in mm/h; snow a quarter
    of it), as td_rain_curtains reckon it, which take over from 8 to 15 km out; where the wind blows
    hard, the drops and the spray blown off the ground lie in streaks along it (about 300 by 40 m,
    finer ones near the eye), thicker on average (up to 1.8 times in a gale). Smooth at the scale of
    a pack's fog steps (no fine noise), so it adds no grain.
*/
float td_mist_sigma(vec3 p, float metres) {
    if (!td_active()) return 0.0;
    float mpb = td_mpb(), hm = td_alt(p.y);
    vec4 w = td_sample(p.xz);
    float near = 1.0 - smoothstep(8000.0, 15000.0, metres);
    if (w.b <= 0.03 || near <= 0.0) return 0.0;
    float rate = 8.0 * w.b * w.b;                                   // mm/h
    float snow = 1.0 - td_lstep(-1.0, 2.0, td_celsius(w));
    float sr = 3.912 / (11000.0 * pow(max(rate, 0.05), -0.63) * mix(1.0, 0.25, snow));
    float windy = smoothstep(4.0, 16.0, length(uWindVector) + 0.5 * uWindGust);
    if (windy > 0.0) {
        // wind-driven: more drops in each line of sight and spray blown off the ground, in streaks downwind
        vec2 r = td_turn(uAirTurn, (p.xz - uAirDriftXZ) * mpb);
        float al = r.x, ac = r.y;
        float fine = 1.0 - smoothstep(150.0, 300.0, metres);
        float n = 0.65 * td_noise2(vec2(al / 320.0, ac / 40.0), 23)
                + 0.35 * mix(0.5, td_noise2(vec2(al / 90.0, ac / 12.0), 24), fine);
        sr *= max(0.3, 1.0 + windy * (0.8 + 2.2 * (n * n - 0.275)));   // a mean of about 1 + 0.8 windy (E[n n] = 0.275)
    }
    return sr * near * (1.0 - smoothstep(td_base_m() - 150.0, td_base_m(), hm));
}

/*
    Extinction (per metre) of the fog lying on the ground at world p (radiation fog in the valleys at
    dawn, sea fog) up to its flat top, V = 100 to 1000 m as the weather reckons it, in slow wisps; it
    thins out over the 25 m under its top (td_ground_fog_depth integrates that along a ray exactly).
    td_ground_fog_body: without the thinning at the top.
*/
float td_ground_fog_body(vec3 p) {
    vec2 gf = td_ground_fog(p.xz);
    if (gf.x <= 0.01) return 0.0;
    float wisp = 0.55 + 0.9 * td_noise(vec3((p.xz - uAirDriftXZ) * td_mpb() / 90.0, td_alt(p.y) / 30.0));
    return wisp * gf.x * 3.912 / (100.0 + 900.0 * (1.0 - gf.x));
}

float td_ground_fog_sigma(vec3 p) {
    if (!td_active()) return 0.0;
    vec2 gf = td_ground_fog(p.xz);
    if (gf.x <= 0.01) return 0.0;
    return td_saturate((gf.y - td_alt(p.y)) / 25.0) * td_ground_fog_body(p);
}

// The integral of clamp(u, 0, 1) du from 0 to u
float td_ramp_integral(float u) {
    return u <= 0.0 ? 0.0 : (u < 1.0 ? 0.5 * u * u : u - 0.5);
}

// How far (blocks) the straight line from a to b runs inside the ground fog whose top is top_m (metres above
// sea level), counting the 25 m under the top by how deep in it each point is: exact, as that depth is linear
// along the line, so a pack's few long fog steps catch a thin layer without flicker
float td_ground_fog_depth(vec3 a, vec3 b, float top_m) {
    float ua = (top_m - td_alt(a.y)) / 25.0, ub = (top_m - td_alt(b.y)) / 25.0, len = distance(a, b);
    if (abs(ub - ua) < 1e-4) return td_saturate(0.5 * (ua + ub)) * len;
    return (td_ramp_integral(ub) - td_ramp_integral(ua)) / (ub - ua) * len;
}

// Both: the extinction (per metre) of the weather's air at world p, `metres` along the view ray.
float td_fog_sigma(vec3 p, float metres) {
    return td_mist_sigma(p, metres) + td_ground_fog_sigma(p);
}

// The top of the air the fog fills (block y), for a pack's fog volume: its own top, or the
// weather's cloud base when higher (rain falls from it; ground fog is held below it).
float td_fog_volume_top(float pack_top) {
    return td_active() ? max(pack_top, uCloudBaseAltitudeY + 16.0) : pack_top;
}

#endif // TD_WEATHER_GLSL
