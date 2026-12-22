/*
    Terrain Diffusion: regional weather for shader packs.

    Include once per program, after #version. Needs GLSL 1.30 or later. Declares its own uniforms
    (all named u...) and Iris' cameraPositionInt and cameraPositionFract (define
    TD_NO_CAMERA_UNIFORMS before the include if the pack declares those itself), and its functions
    are all named td_..., so it can sit next to any pack's code. The Terrain Diffusion mod sets the
    uniforms through Iris; without the mod they are 0 and td_active() is false, so a pack can fall
    back to its own weather.

    Coordinates are true world block coordinates; heights are block y. A block is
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
    block 2: RG the low wind (m/s, x east, z south) as 0.5 + v / 80; BA reserved.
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

uniform sampler2D uWeatherGridTex;
uniform sampler2D uCloudLayersTex;
uniform sampler3D uCloudShapeTex;
uniform sampler3D uCloudDetailTex;
uniform vec2 uWeatherGridOriginXZ;
uniform float uWeatherGridWorldSize;      // 0 while there is no regional weather
uniform vec2 uWeatherFarOriginXZ;         // the far grid's corner (blocks)
uniform float uWeatherFarWorldSize;       // its width (blocks), about 600 km; 0 while there is none
uniform float uWorldScaleMetersPerBlock;  // 5 at scale 6, 15 at scale 2
uniform float uCloudBaseAltitudeY;        // cloud base (lifting condensation level)
uniform float uCloudTopAltitudeY;         // tropopause: the highest storm tops
uniform float uSeaLevelY;
uniform float uDhRenderDistanceBlocks;    // how far the world is drawn: the farthest of Distant Horizons, Voxy, view distance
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
uniform vec4 uCloudOptions;               // x shadows on the ground 0/1, y reach (blocks), z noise ready 0/1, w replace the pack's clouds 0/1
uniform vec4 uTempGrade;                  // x air degC over the player (smoothed ~25 s), y grade strength 0..1 (0 off, indoors,
                                          // underwater), z heat shimmer 0..1 (hot, dry, clear, outdoors), w seconds (wraps every 20 pi s)
uniform vec4 uPrecipSlant;                // x,y rain slant (horizontal blocks per block of fall, downwind), z snow slant,
                                          // w 1 = the mod already slants the weather geometry by the wind (drop the pack's tilt)
uniform vec2 uCloudMidWind;               // wind of the middle cloud layer (m/s, about 4 km): with uCloudUpperWind the shear
                                          // that bends fall streaks and cirrus hooks
uniform vec4 uCloudAir;                   // the free troposphere over the player: x static stability d(theta)/dz (K/km),
                                          // y relative humidity 0..1, z bulk Richardson number 850-500 hPa, w 500-250 hPa
                                          // (all 0: not known)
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

    Precision: the integer part is exact in a float up to 2^24 blocks. The small terms are added
    together before the large one, so the sum is off by about one float step of the result (1/32
    block around 435 000 blocks, 1/16 around 1 000 000): far below the weather's texels (hundreds
    of blocks) and the ground fog's. Patterns with a short repeat (td_wind_displacement) take the position from
    td_world_pos_wrapped, which drops whole repeats in integer maths first and stays precise
    anywhere.
*/

// World position of a player-space position (relative to the camera, as gbufferModelViewInverse gives it)
vec3 td_world_pos(vec3 scene_pos) {
    return vec3(cameraPositionInt) + (cameraPositionFract + scene_pos);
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

// Heights in metres above sea level, and back to block y.
float td_alt(float y) { return (y - uSeaLevelY) * td_mpb(); }
float td_y(float metres) { return uSeaLevelY + metres / td_mpb(); }
float td_base_m() { return td_alt(uCloudBaseAltitudeY); }
float td_tropo_m() { return max(td_alt(uCloudTopAltitudeY), td_base_m() + 2500.0); }
// The middle layer (altocumulus, altostratus, lenticular) and the high one (cirrus).
const float TD_MID_THICK = 2000.0;
float td_mid_base_m() { return max(td_base_m() + 1400.0, 0.3 * td_tropo_m()); }
float td_high_m() { return max(0.82 * td_tropo_m(), td_mid_base_m() + TD_MID_THICK + 1500.0); }

// How far the ground curves away below a point at horizontal distance d (blocks), in blocks:
// far cloud layers sink towards the horizon.
float td_curve(float d) {
    float m = d * td_mpb();
    return m * m / (2.0 * 6.371e6) / td_mpb();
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

// Value noise, 0..1.
float td_noise(vec3 p) {
    vec3 i = floor(p);
    vec3 f = p - i;
    vec3 u = f * f * (3.0 - 2.0 * f);
    ivec3 c = ivec3(i);
    float a = td_hash1(c), b = td_hash1(c + ivec3(1, 0, 0));
    float d = td_hash1(c + ivec3(0, 1, 0)), e = td_hash1(c + ivec3(1, 1, 0));
    float g = td_hash1(c + ivec3(0, 0, 1)), h = td_hash1(c + ivec3(1, 0, 1));
    float k = td_hash1(c + ivec3(0, 1, 1)), l = td_hash1(c + ivec3(1, 1, 1));
    return mix(mix(mix(a, b, u.x), mix(d, e, u.x), u.y), mix(mix(g, h, u.x), mix(k, l, u.x), u.y), u.z);
}

// 2D value noise, 0..1 (salt picks an independent one), and two at once.
float td_noise2(vec2 p, int salt) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * (3.0 - 2.0 * f);
    ivec3 c = ivec3(ivec2(i), salt);
    float a = td_hash1(c), b = td_hash1(c + ivec3(1, 0, 0));
    float d = td_hash1(c + ivec3(0, 1, 0)), e = td_hash1(c + ivec3(1, 1, 0));
    return mix(mix(a, b, u.x), mix(d, e, u.x), u.y);
}
vec2 td_noise2x2(vec2 p, int salt) {
    vec2 i = floor(p);
    vec2 f = p - i;
    vec2 u = f * f * (3.0 - 2.0 * f);
    ivec3 c = ivec3(ivec2(i), salt);
    vec2 a = td_hash2(c), b = td_hash2(c + ivec3(1, 0, 0));
    vec2 d = td_hash2(c + ivec3(0, 1, 0)), e = td_hash2(c + ivec3(1, 1, 0));
    return mix(mix(a, b, u.x), mix(d, e, u.x), u.y);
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

// Cloud shadows on the ground wanted (the player's setting).
bool td_cloud_shadows() { return uCloudOptions.x > 0.5; }

// The shape noise at uvw (one tile per unit); value noise stands in until the textures are made.
vec4 td_shape(vec3 uvw) {
    if (td_has_noise()) return textureLod(uCloudShapeTex, uvw, td_lod);
    float a = td_noise(uvw * 4.0), b = td_noise(uvw * 8.0 + 31.7), c = td_noise(uvw * 16.0 + 7.9);
    return vec4(mix(a, b, 0.3), a, b, c);
}

vec4 td_detail_noise(vec3 uvw) {
    if (td_has_noise()) return textureLod(uCloudDetailTex, uvw, td_lod);
    float a = td_noise(uvw * 4.0 + 3.3), b = td_noise(uvw * 8.0 + 11.1), c = td_noise(uvw * 16.0 + 5.2);
    return vec4(a, b, c, a);
}

// --- cloud and precipitation ----------------------------------------------------------------

// Extinction of thick cloud and of heavy rain (per metre).
const float TD_CLOUD_EXTINCTION = 0.035;
const float TD_RAIN_EXTINCTION = 0.0016;
// Of the middle cloud (thinner, less water) and of lenticular clouds.
const float TD_MID_EXTINCTION = 0.022;
// Optical depth straight up through the thickest high cloud (ice: thin and bright).
const float TD_HIGH_DEPTH = 0.9;

// Set by the density functions for the light: how much light a sample scatters onward from
// where it lies in its cloud (low in the creases between billows and at the base, 1 on the
// rounded tops of the lobes). 1 for layers.
float td_inscatter = 1.0;
// Set by td_convective for the march: how far inside the nearest heaped cloud's coarse shape the
// sample lies (in its own size: about -0.15 at the outermost billows, 0.35 well inside the
// lobes; -1 with none near), so the march steps finely only through the surface.
float td_cloud_x = -1.0;
float td_cloud_r = 1000.0;      // (and its radius, metres)
float td_cu_g2 = -1e4;           // (td_cu_size: how far inside the next deepest heaped cloud)
float td_cu_room = 1e4;          // (td_cu_size: how far the deepest one's billows may push out)
// (td_convective: the shear through the cumulus layer, the middle layer's wind against the cloud base's:
// xy its direction, z 0..1 how strong, 1 from about 8 m/s)
vec3 td_cu_shear = vec3(1.0, 0.0, 0.0);
float td_cloud_sd = -1e4;       // (and how far inside its surface, metres; 1e4: other cloud)
// Pileus: how likely a rising tower here pushes a moist layer above it into a cap (td_low_cloud sets
// it, 0..1), and how far inside the nearest cap the sample is (metres; td_cu_size, -1e4 with none).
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
    vec2 d = td_dir_of(wind), n = vec2(-d.y, d.x);
    // (where one set of rows gives way to another, the changeover wanders at the rows' own scale,
    // so the rows fork between clouds instead of along a seam)
    vec2 jit = bend.yx + (td_noise2x2(q / (1.5 * sp), 38) - 0.5) * 0.8;
    float rows = td_lines(q + bend * (0.55 * sp), d, sp, 2000.0, 43, jit);
    // the breaks in the rows are long along them, short across
    float gaps = smoothstep(0.15, 0.45, td_noise2(vec2(dot(q, d) / (2.5 * sp), dot(q, n) / (0.8 * sp)), 34));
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

// How far inside a rounded turret a point is (about metres; < 0 outside), dm metres from its
// cloud's middle, z above its base: the turret stands at c, rk wide at its widest, zc above the
// base (low down: some tens of metres), and rounds over up to its top tk; below zc its sides curve
// in a little (foot: the lower semi-axis in zc; 1.9 a foot about 0.85 as wide, 6 a near-vertical
// one): an ellipsoid (loaf 0), or with steeper sides and a broader top (loaf 1: a loaf).
float td_column(vec2 dm, float z, vec2 c, float rk, float tk, float zc, float loaf, float foot) {
    vec2 dc = (dm - c) / rk;
    float a = z >= zc ? max(tk - zc, 1.0) : foot * zc + 1.0;
    float dz = (z - zc) / a;
    float r2 = dot(dc, dc), z2 = dz * dz;
    z2 *= mix(1.0, z2, loaf);
    // the semi-axis towards the point, so that the depth is about the same on the sides and the top
    return (1.0 - sqrt(r2 + z2)) * mix(rk, a, z2 / max(r2 + z2, 1e-6));
}

/*
    The heaped clouds of one size. Each cell of a jittered grid (s metres; rot turns the grid, so the
    sizes' grids never line up) may hold one cloud. Its middle, size, height, build, base and
    turrets come from a hash of the cell, so the field never repeats; whether it is there, and how
    big it grows, from the local cover (presence), so clouds shrink away towards clear sky instead
    of being cut off. Middles lie 0.25..0.75 across their cell and no cloud reaches further than
    0.75 of it from its middle, so only the 2x2 cells nearest the point can reach it.
    A cloud is a flat base and nt turrets standing on it, half-ellipsoids rounding over all the way
    up: a squat heap is one broad dome with lower domes on its shoulders (cumulus humilis, wider
    than tall); a tall one a narrower tower rising from a broader mass of lower turrets (congestus).
    The cauliflower comes from the creases where they meet and from the billows (td_convective).
      pf, pg: how present the clouds are, from the local cover pf.x and how much the
        organisation gathers it, pg.x (td_organise's x; 0: never reckoned at the clouds' middles):
        saturate(pf.y pf.x + pf.z + pg.y g) pf.w (1 - pg.z g), g = saturate(pg.x - 1); in streets
        reckoned at each cloud's middle, not at the point,
      radii: smallest and largest radius (of the cell; most clouds are small, a few large),
      tall: height range (of the depth convection reaches),
      hw: height per visible width (x squattest, y tallest build; the visible width is about
        1.5 R), z up to how many times taller the biggest of them grow where they tower, w 0..1:
        how strictly the big ones keep that shape where the depth stops them (0: in a shallow
        layer they spread out to 2.7 times as wide as tall, humilis; 1: no wider than their
        build, so deep air makes mediocris and towers, not broad mounds),
      bulge: how much wider (> 1) or narrower the clouds are at this height,
      sdir, stretch: the clouds stretch along sdir, by up to 1 + stretch times; align 0..1: their
        turrets line up along it (streets: bumpy rows of domes, not smooth sausages),
      grow: how much bigger than their radii they grow (with the cover: td_convective).
    best keeps the cloud the point lies deepest in: x how far inside its sides and top (about
    metres, > 0 inside; the flat base, the same under every cloud, is td_convective's), y the
    point's height as a fraction of that cloud's, z its radius (metres; for a squat cloud a little
    more than its height, so that its billows are in proportion to it).
*/
void td_cu_size(vec2 q, float z, float s, mat2 rot, int salt, vec4 pf, vec3 pg, vec2 radii, vec2 tall,
                vec4 hw, int nt, float depth, float strength, float storm,
                float spread, float bulge, vec2 sdir, float stretch, float align, float grow, inout vec3 best) {
    float gat = td_saturate(pg.x - 1.0);
    float presence = td_saturate(pf.y * pf.x + pf.z + pg.y * gat) * pf.w * (1.0 - pg.z * gat);
    bool rowk = pf.y > 0.0 && pg.x > 0.0 && td_row_o.x > 0.0;
    if (presence <= 0.0 && !rowk) return;
    // no cloud of this size reaches up here
    float zmax = depth * td_saturate(tall.y + 0.12 * storm);
    // (the billows on the tops push up to about a quarter of a cloud's width above them)
    if (z > 1.15 * max(mix(min(zmax, 1.6 * max(radii.y, 0.58) * s * hw.y * hw.z), zmax, storm), 100.0) + (td_pileus_k > 0.0 ? 450.0 : 0.0)) return;
    vec2 r2 = rot * q / s;
    vec2 wr = rot * sdir;
    vec2 cell0 = floor(r2), f = r2 - cell0;
    vec2 off = vec2(f.x >= 0.5 ? 1.0 : -1.0, f.y >= 0.5 ? 1.0 : -1.0);
    for (int k = 0; k < 4; k++) {
        vec2 cell = cell0 + vec2(float(k & 1), float(k >> 1)) * off;
        vec4 hh = td_hash4(vec3(cell, float(salt)));
        vec3 hi = hh.xyz;                                     // middle (x, z), presence
        // (no cloud of this cell reaches further than 0.73 of a cell from its middle: 1.3 R,
        // el times along sdir)
        vec2 d = r2 - cell - 0.25 - 0.5 * hi.xy;
        if (dot(d, d) > 0.53) continue;
        // (in streets, whether it is there and how big it grows from the rows at its middle, not
        // at the point: no cloud cut off along a row's edge)
        float pm = presence;
        if (rowk) {
            float ratio = td_street_mult(-(d * rot) * s);
            float gm = td_saturate(pg.x * ratio - 1.0);
            pm = td_saturate(pf.y * pf.x * ratio + pf.z + pg.y * gm) * pf.w * (1.0 - pg.z * gm);
        }
        float member = smoothstep(hi.z - 0.15, hi.z + 0.15, pm);
        if (member <= 0.0) continue;
        vec3 lo = fract(hh.www * vec3(7.0, 49.0, 343.0) + hh.xyz * 0.37);   // height, base and stretch, size
        float el = 1.0 + stretch * lo.y;
        // its own size (bigger the more cloud there is; smaller where it is only just there),
        // swollen where the cover is near full; never so big that it reaches past the cells
        // searched (1.3 R, el times along sdir)
        float R0 = min(mix(radii.x, radii.y, lo.z * lo.z) * s * sqrt(member) * grow, 0.56 * s / el);
        float R = min(R0 * (1.0 + spread), 0.56 * s / el);
        // where the point is: metres from the middle, the cloud stretched along sdir, its sides
        // bulging out and drawing in (and out of its reach at its largest: nothing more to work out)
        float along = dot(d, wr);
        vec2 dm = (d - wr * (along * (1.0 - 1.0 / el))) * (s / bulge);
        if (dot(dm, dm) > 1.69 * R * R) continue;
        // its height: from the depth convection reaches, no taller than its width and build allow
        // (only big clouds tower; storms are as tall as the air lets them); and no wider than
        // about 2.7 times its height (1.3 R: a shallow layer makes more, smaller clouds, not broad
        // flat ones whose undersides fill the view like plates),
        // unless they spread out under the inversion where the cover is near full
        float build = fract(lo.x * 7.31 + hi.x * 3.17);
        float hwb = mix(hw.x, hw.y, build) * mix(1.0, hw.z, lo.z);
        float top = depth * td_saturate(mix(tall.x, tall.y, mix(lo.x, lo.z, 0.5)) * mix(0.72, 1.0, strength) + 0.12 * storm);
        // (where the depth stops it, it keeps its build in deep air: narrower, not a broad mound)
        float wmax = mix(1.3, 0.66 / hwb, smoothstep(0.0, 0.6, hw.w) * (1.0 - storm));
        R0 = min(R0, wmax * top);
        R = min(R, R0 * (1.0 + spread));
        // (never a thin column: at most about three times as tall as wide even in a storm, where
        // the flanking towers stand big and broad)
        top = min(top, mix(1.6, 3.5, storm) * R0 * hwb);
        top = clamp(top, 100.0, max(depth, 100.0));
        R = min(R, 1.3 * top * (1.0 + spread));
        // (above its turrets' tops only the billows on them: those are not cut off flat at its
        // height, which would make every heap a pancake and every tower a drum)
        // pileus: over a tall tower that is still rising (about one in eight at any time: the cap
        // lasts some minutes before the tower punches through it), where a moist layer lies above
        // its top, the air lifted over the top condenses into a thin smooth cap, a hood wider
        // than the tower's crown, arched over it some hundreds of metres above
        if (td_pileus_k > 0.0) {
            float tk_p = smoothstep(0.9, 1.4, top / (1.6 * R));
            float hp = fract(hh.w * 41.3 + hi.x * 3.7);
            // (a cap lasts a few minutes before the tower punches through it, and only a vigorously
            // rising tower lifts the layer enough: about one tall tower in eight at any time)
            if (tk_p > 0.0 && hp < 0.13 * td_pileus_k) {
                float rc = 0.85 * R * mix(1.0, 1.35, fract(hp * 17.1));
                float rr = length(dm) / rc;
                float zl = top + mix(120.0, 320.0, fract(hp * 7.7)) + 0.12 * top - 0.35 * rc * rr * rr;
                float hc = mix(45.0, 110.0, fract(hp * 29.3)) * (1.0 - rr * rr);
                td_cap_g = max(td_cap_g, (hc - abs(z - zl)) * tk_p);
            }
        }
        if (z > top + min(0.25 * R, 0.3 * top)) continue;
        // (a wide one is a mound of domes, not one flat lens)
        float wide_k = smoothstep(0.9, 1.3, R / top);
        if (dot(dm, dm) > 1.69 * R * R) continue;
        // how tall it is for its width: 0 a squat heap .. 1 a tower
        float tower_k = smoothstep(0.55, 1.3, top / (1.6 * R));
        // the turrets, all standing on the base (widest low down: no lips, no stacked plates):
        // the lead one broad (a squat heap's mound, round, flat-topped only on some of the
        // smaller ones; a tower's column, narrower) near the middle; the others domes about as
        // tall as wide on its shoulders and out past it, of all heights: on half the clouds one or
        // two rise a tenth to a quarter above the lead, so the tops are uneven heaps of domes
        // (not pancakes) and no two clouds have the same outline
        float rise = step(0.5, fract(hh.w * 13.71 + hi.y * 5.13)) * (1.0 - tower_k);
        float rise2 = rise * step(0.5, fract(hh.w * 29.37 + hi.x * 7.71));
        // every turret is widest at the same height, low down (some tens of metres over the base,
        // at most 150 m): no turret's rim stands out over another's lower down or higher up, which
        // from below are stacked plates and lips with dark undercuts
        float zc0 = min(0.15 * top, 150.0);
        float lead_tk = top;
        vec2 lead_c = vec2(0.0);
        // (how far from the lead's middle the others may reach: its own width a quarter of the way
        // up, so that no foot is wider than the body over it, a lampshade)
        float lim = R;
        // (joined smoothly: where two turrets meet, the crease between them fills, so their
        // flanks run on into one rounded flank)
        float sk = 0.4 * R;
        float g = -1e4;
        // its build lopsided: the newest, tallest thermals rise at one end and the older ones, lower and
        // spreading, trail off from them at the other, a flat-based tail (Malkus 1952: in shear the
        // growing towers stand on the upshear side, the decaying ones are carried downshear; without
        // shear every heap is still lopsided, the end its thermals rose from at random)
        vec2 adir = vec2(fract(hh.w * 91.7 + hi.y) - 0.5, fract(hh.x * 53.3 + lo.z) - 0.5);
        adir = adir * inversesqrt(max(dot(adir, adir), 1e-4)) * (1.0 - td_cu_shear.z) + 2.0 * td_cu_shear.z * (rot * td_cu_shear.xy);
        adir *= inversesqrt(max(dot(adir, adir), 1e-4));
        float asym = mix(0.55, 1.0, td_cu_shear.z) * (1.0 - 0.6 * wide_k * (1.0 - tower_k));
        for (int t = 0; t < 4; t++) {
            if (t >= nt) break;
            vec4 th = fract(hh.wzyx * (17.31 + 11.13 * float(t)) + lo.xyzx * (3.71 + 5.37 * float(t)));
            vec2 c; float rk, tk, loaf = 0.0, foot = 6.0, zcl = min(zc0, 0.5 * top);
            if (t == 0) {
                c = (th.xy - 0.5) * ((0.3 + 0.25 * wide_k) * R) - adir * (0.22 * asym * R);
                rk = R * mix(mix(mix(0.8, 0.92, th.z), mix(0.74, 0.88, th.z), wide_k), mix(0.6, 0.76, th.z), tower_k);
                // (never reaching past 1.1 R: with its billows still inside the reach searched, so
                // no end is sliced off flat)
                c *= min(1.0, max(1.1 * R - rk, 0.0) / max(length(c), 1e-4));
                // (a tower's lead column stops short of the top: its crown is the turrets rising from it)
                tk = top * mix(mix(mix(0.66, 0.92, th.w), mix(0.74, 0.86, th.w), rise), mix(0.86, 0.95, th.w), tower_k);
                lead_tk = tk;
                lead_c = c;
                float u = (0.25 * top - zc0) / max(tk - zc0, 1.0);
                lim = 1.05 * rk * sqrt(max(1.0 - u * u, 0.0));
                // (its foot rounds in a little under the shoulders)
                foot = 3.0;
                // (a broad humilis keeps a domed top: no loaf wider than about twice as tall)
                loaf = 0.35 * fract(th.z * 5.71 + th.w * 2.33) * (1.0 - tower_k) * (1.0 - rise)
                     * (1.0 - smoothstep(0.75, 1.25, R / top));
                // (a tower keeps its width up its height (not a haystack narrowing upwards over a base that
                // sticks out) and rounds over in a dome, a bullet, not a loaf's flat top: clouds-v4, after
                // the photographs, where a congestus is a heap of rising bubbles, no stack of bread rolls;
                // a flat-topped column with the crown's bubbles rising from it read as a ball on a ball,
                // a snowman: widest half way up, nearly straight down to the base below that)
                zcl = mix(min(zc0, 0.5 * tk), 0.45 * tk, tower_k);
                foot = mix(3.0, 2.5, tower_k);
                loaf = max(loaf, 0.12 * tower_k);
            } else if (t <= 2 && tower_k > 0.05) {
                // a tower's crown: the newest, highest thermals, domes about half the column's width
                // rising out of its top to the cloud's full height, off its middle (Scorer and Ludlam
                // 1953's bubbles: each rises as a vortex ring, a rounded cap with a narrower stem)
                vec2 dir = th.xy - 0.5;
                float rkl = R * mix(0.6, 0.76, 0.5);
                rk = rkl * mix(0.42, 0.62, th.w) * mix(1.0, 0.85, float(t - 1));
                c = lead_c + dir * (rkl * mix(0.18, 0.5, th.z) * inversesqrt(max(dot(dir, dir), 1e-4)));
                float ht = fract(th.z * 7.13 + th.w * 3.31);
                tk = top * mix(mix(0.94, 1.04, ht), mix(0.86, 0.96, ht), float(t - 1));
                // (widest well up, a cap on a stem inside the column)
                float gc = td_column(dm, z, c, rk, tk, 0.55 * tk, 0.1, 6.0);
                gc = mix(-1e4, gc, smoothstep(0.05, 0.35, tower_k));
                float sh = max(sk - abs(g - gc), 0.0) / sk;
                g = max(g, gc) + 0.25 * sk * sh * sh;
                continue;
            } else {
                vec2 dir = th.xy - 0.5;
                if (align > 0.0) dir = mix(dir, wr * dot(dir, wr) + vec2(-wr.y, wr.x) * (0.25 * dot(dir, vec2(-wr.y, wr.x))), 0.85 * align);
                float up = t == 1 ? rise : (t == 2 ? rise2 : 0.0);
                // (their sides straight down to the base: the lower ones are the shoulders of one
                // body, not plates round it)
                rk = min(R * mix(mix(mix(0.38 + 0.06 * wide_k, 0.58, th.w), mix(0.42, 0.56, th.w), up), mix(0.5, 0.66, th.w), tower_k), lim);
                // (out from the lead's middle, but within its footprint: a dome on one side of the
                // lead's; a rising one nearer the middle)
                // (a heap's shoulder domes may stand out past the lead's footprint by up to half their
                // own width: its outline from above a lobed cluster of thermals, not a disc; Plank 1969's
                // photographs of Florida cumulus)
                // (the older ones mostly downshear of the lead, and further out, lower: the tail)
                dir = dir * inversesqrt(max(dot(dir, dir), 1e-4)) + adir * (1.3 * asym * (1.0 - up));
                dir *= inversesqrt(max(dot(dir, dir), 1e-4));
                float tail = asym * max(dot(dir, adir), 0.0) * (1.0 - up);
                float off = min(R * mix(mix(0.3, 0.62, th.z), mix(0.45, 0.7, th.z), wide_k) * mix(1.0, 0.7, up) * (1.0 + 0.45 * tail),
                                max(lim - rk * mix(0.5, 1.0, tower_k), 0.0) + 0.3 * R * tail);
                // (never past 1.15 R: inside the reach searched)
                off = min(off, 1.15 * R - rk - length(lead_c));
                c = lead_c + dir * max(off, 0.0);
                float ht = fract(th.z * 7.13 + th.w * 3.31);
                tk = mix(top * mix(0.55, 0.9, ht), min(top, lead_tk * mix(1.1, 1.25, ht)), up);
                tk = mix(tk, top * mix(0.3, 0.75, ht), tower_k) * (1.0 - 0.35 * tail);
                loaf = 0.6 * tower_k;
            }
            // (above its top, with the point already well inside the others, it adds nothing)
            if (z > tk && g > sk) continue;
            float gc = td_column(dm, z, c, rk, tk, min(zcl, 0.5 * tk), loaf, foot);
            float sh = max(sk - abs(g - gc), 0.0) / sk;
            g = max(g, gc) + 0.25 * sk * sh * sh;
        }
        // (metres inside its sides and top)
        float rad = 0.5 * (R + min(R, 1.2 * top));
        // (and how far its billows may push out: not past the reach searched, where the cloud
        // would be cut off in a smooth, curved wall)
        if (g > best.x) { td_cu_g2 = best.x; best = vec3(g, z / top, rad); td_cu_room = 1.3 * R - length(dm); }
        else td_cu_g2 = max(td_cu_g2, g);
    }
}

/*
    Heaped cloud at q (metres, moving with the clouds), z metres above the base: cumulus,
    congestus and cumulonimbus, each cloud on its own (td_cu_size): many small ones, fewer
    middling ones and, here and there, a few large ones, in clusters and with clear sky between
    (the local cover swings around the weather's cover over tens of kilometres, and org arranges
    it: td_organise). Each rises to its own height in turrets and rounds off; small ones stay
    wider than tall, only the big ones tower. Towers lean downshear. trunk (td_low_cloud): a
    storm's main tower, x metres inside it (< 0 outside), y the point's height as a fraction of
    it. Cellular billows give the cauliflower and its creases; the base frays into wisps (fractus).
*/
float td_convective(vec2 q, float z, float depth, float cover, float tower, float storm, float detail,
                    vec4 org, vec2 low_dir, vec2 trunk) {
    vec2 up = td_upper_dir();
    vec2 qs = q - up * (z * mix(0.1, 0.28, tower));
    // where the clouds cluster and where the sky stays clear (and a gentle warp, so the grids
    // the clouds sit on never show)
    vec2 nn = td_noise2x2(qs / 13000.0, 11);
    float n1 = nn.x, n2 = nn.y;
    qs += (nn - 0.5) * 2400.0;
    float meso = n1 * 0.6 + n2 * 0.4;
    // (fair-weather cumulus over even ground fill the sky about evenly, tens of kilometres round: the
    // swing is milder where the cover is low, or whole regions some 10 km across stood empty)
    float swing = mix(0.55, 1.0, td_lstep(0.3, 0.5, cover)) * (1.0 - 0.65 * td_lstep(0.5, 1.0, cover)) * (1.0 - 0.7 * storm) * (1.0 - 0.6 * td_saturate(0.5 * org.z + org.w));
    float cl = cover * (1.0 + swing * (smoothstep(0.15, 0.85, meso) * 2.0 - 1.0)) * org.x;
    // the storm's trunk: a cloud of its own (its radius 1601 m marks it: its billows are lobes of
    // some hundreds of metres on the towers it is built of, not the size of the trunk)
    vec3 best = vec3(-1e4, 0.0, 1000.0);
    td_cu_g2 = -1e4;
    td_cu_room = 1e4;
    td_cap_g = -1e4;
    {
        // (the base's wind about 1.4 times the wind near the ground, as for the middle layer's shear)
        vec2 shv = td_mid_wind() - 1.4 * uWindVector;
        float shl = length(shv);
        td_cu_shear = vec3(shl > 0.3 ? shv / shl : up, smoothstep(1.5, 8.0, shl));
    }
    if (trunk.x > -2000.0) best = vec3(trunk.x, trunk.y, 1601.0);
    // the flat base, the condensation level: a little higher here and lower there over some
    // hundreds of metres, the same under every cloud
    float zb = detail > 0.0 ? z - 70.0 * td_noise2(qs / 600.0, 12) : z - 35.0;
    if (cl > 0.0) {
        float strength = td_saturate(cl * 1.2);
        // high cover: the clouds swell out sideways, so they merge (where the weather's cover is
        // high, not where streets or cells only gather it)
        float spread = 0.8 * smoothstep(0.4, 1.0, min(cl, cover * 1.15));
        // (the sides bulge out and draw in with the billows: td_column and the lobes below)
        float bulge = 1.0;
        // the large clouds come in some regions and not in others (and where open cells meet)
        float large = max(td_lstep(0.35, 0.75, n1), max(org.w, storm));
        // where streets and cells gather the cloud, it comes in middling clouds more than in specks
        float gather = td_saturate(org.x - 1.0);
        // stretched along the wind aloft a little, along the low wind in streets (never more than
        // a quarter as long again as wide: rows of roundish clouds), their turrets lined up along it
        vec2 sdir = mix(up, low_dir, smoothstep(0.0, 0.5, org.z));
        float sl = length(sdir);
        sdir = sl > 0.05 ? sdir / sl : low_dir;
        float stretch = 0.25;
        // how tall for their width (height per visible width): small clouds stay squat (humilis),
        // middling ones grow to as tall as wide (mediocris), and where the air lets them tower
        // the bigger ones grow taller than wide (congestus)
        float grow = sqrt(tower);
        // how much of the sky they fill follows the cover: few small clouds where it is low; more,
        // then bigger ones as it rises (the middling and large ones most), until near full cover
        // they spread and merge, with gaps between (broken cloud), not a deck
        float fk = smoothstep(0.15, 0.85, cl);
        // how deep the air lets them grow decides their kind: in a shallow layer humilis, wider
        // than tall even when big; deeper, mediocris about as tall as wide, the big ones keeping
        // that shape where the depth stops them (not spreading into broad mounds)
        // (clouds-v4: from about 0.7 km of depth: a fair-weather layer 1 to 1.5 km deep makes clouds about
        // half as tall as wide and more, as photographed (Plank 1969), not 2.7 times as wide as tall)
        float med = smoothstep(700.0, 2200.0, depth);
        // (from about 1.5 km of depth up, the middling ones grow as tall as wide: mediocris)
        float medh = sqrt(med);
        td_cu_size(qs, z, 1100.0, mat2(1.0, 0.0, 0.0, 1.0), 1,
                   vec4(cl, 2.1, 0.0, 1.0 - 0.5 * storm), vec3(org.x, 0.0, 0.35),
                   vec2(0.2, 0.55), vec2(0.4, 0.95), vec4(mix(0.35, 0.7, medh), mix(0.7, 1.25, medh), mix(1.0, 1.3, grow), med), detail > 0.0 && td_view_m < 12000.0 ? 3 : 2,
                   depth, strength, storm, spread, bulge, sdir, stretch, org.z, mix(1.25, 1.85, fk), best);
        td_cu_size(qs, z, 3200.0, mat2(0.8196, 0.5729, -0.5729, 0.8196), 2,
                   vec4(cl, 2.2, 0.04 + 0.4 * tower, 1.0), vec3(org.x, 0.45, 0.0),
                   vec2(0.18, 0.58), vec2(0.3, 1.0), vec4(mix(0.42, 0.75, medh), mix(0.8, 1.35, medh), mix(1.0, 2.0, grow), med), 3,
                   depth, strength, storm, spread, bulge, sdir, stretch, org.z, mix(1.25, 2.7, fk), best);
        // (the large ones follow the weather's cover, swung, but not where rows and rings only
        // gather it: there the walls are of middling clouds, the biggest where cells meet)
        float cw = cl / max(org.x, 1.0);
        td_cu_size(qs, z, 9000.0, mat2(0.2963, 0.9551, -0.9551, 0.2963), 3,
                   vec4(cw, 1.6, -0.35 + 0.25 * storm + 0.5 * org.w, max(large, smoothstep(0.35, 0.8, cw))), vec3(0.0),
                   vec2(0.22, 0.6), vec2(0.6, 1.0), vec4(mix(0.45, 0.75, med), mix(0.85, 1.3, med), mix(1.0, 2.0, grow), med), 4,
                   depth, strength, storm, spread, bulge, sdir, stretch * 0.5, 0.0, mix(1.0, 1.5, fk), best);
    }
    // (the sides and top billow; the base is cut off square below them all, a plane with a sharp,
    // lobed edge, not a skirt tapering away to nothing, which a ray could only graze)
    float side = best.x;
    // (near its edge the base frays upwards in notches some hundreds of metres across, so a base
    // seen edge-on is a broken line, not a ruler-straight rim)
    float rim = 1.0 - smoothstep(0.0, 0.25 * best.z, side);
    if (rim > 0.0 && z < 160.0) zb -= min(120.0, 0.25 * best.z) * rim * (detail > 0.0 ? td_noise2(qs / 300.0, 13) : 0.5);
    best.x = min(best.x, zb);
    // (how far inside, in its own size, for the march)
    td_cloud_x = best.x / best.z;
    td_cloud_r = best.z;
    td_cloud_sd = best.x;
    // (a pileus' cap: smooth, thin, apart from the tower; its own surface for the march)
    // (thin, about optical depth 2 to 4 through: a hood the tower's top shows through a little)
    float cap = td_saturate(td_cap_g / max(12.0, 1.5 * max(0.0019 * td_view_m + 0.3, td_pixel_m))) * 0.4;
    if (td_cap_g > -1e3) {
        // (the march steps finely through it, as through a heap's surface: a thin cap a coarse step
        // would hit or miss by chance)
        td_cloud_x = max(td_cloud_x, td_cap_g / max(td_cloud_r, 1.0));
        td_cloud_sd = max(td_cloud_sd, td_cap_g);
    }
    td_sky_vis = 1.0;
    if (td_cloud_x < -0.22) {
        td_inscatter = 1.0;
        td_base = vec2(1.0, 0.0);
        return cap;
    }
    float coarse = smoothstep(-0.12, 0.4, td_cloud_x);
    float hh = best.y;
    float body;
    float wall = side;      // metres inside its (billowed) sides, the base left out
    float lobe_l = 0.6;     // 0 deep in a crease .. 1 on the round top of a bulge
    float lee = 0.0;        // 1 on a big cloud's lobe face turned from the sun
    // the billows: all octaves near; far away the coarse lobes still, on clouds big enough to show
    // them (a storm's tower 100 km off), not on small ones (they would only shimmer)
    bool trunk_k = abs(best.z - 1601.0) < 0.5;
    float det = max(detail, td_far_detail * smoothstep(0.012, 0.035, (trunk_k ? 4000.0 : best.z) / max(td_view_m, 1.0)));
    // about a pixel here (metres)
    float px = max(0.0019 * td_view_m + 0.3, td_pixel_m);
    if (det > 0.0) {
        vec3 p3 = vec3(qs.x, z, qs.y);
        // billows in proportion to the cloud: small for a small cumulus, broad on a tower; on a
        // storm's trunk lobes the size of a big tower's near, coarser far away (where those
        // would be under a pixel: a far storm's crown still shows its lobes)
        // (on a tower no broader than about its own radius: a billow the tower's width, pushing in all
        // round at one height, pinched it into a stack of two or three balls, a snowman; clouds-v4)
        float b1 = clamp(best.z * mix(1.4, 0.85, tower), 240.0, mix(1500.0, 2000.0, tower));
        if (trunk_k) b1 = clamp(16.0 * px, 2600.0, 5000.0);
        vec4 da = td_detail_noise(p3 / b1);
        // the cauliflower: round bulges, each octave about half as big again as the next, each
        // pushing the surface out or in by about half its own size (bulges on bulges, sharp creases
        // between: a crisp outline, never a froth of specks); an octave fades out as it shrinks
        // to a couple of pixels (it would only sparkle), the finest only near
        vec3 sa = (0.25 * b1) * vec3(1.0, 0.5, 0.25);
        vec3 wa = smoothstep(vec3(2.0), vec3(5.0), sa / px) * det;
        // (on a storm's trunk the smallest of these octaves only near: lobes on lobes some hundreds of
        // metres across all over a wall kilometres high read as pumice, a rock's pitted face)
        if (trunk_k) { wa = smoothstep(vec3(4.0), vec3(10.0), sa / px) * det; wa.z *= 0.4; }
        vec3 ra = 1.0 - (1.0 - da.rgb) * (1.0 - da.rgb);
        float disp = dot((ra - 0.62) * sa, wa);
        float fine_w = detail > 0.0 ? smoothstep(2.0, 5.0, 0.29 * sa.x / px) : 0.0;
        // (on a storm's trunk the finest only close by: further off its creases are narrower than
        // the light can reach into, dark pock-marks on the sunlit wall)
        if (trunk_k) fine_w *= smoothstep(6.0, 14.0, 0.29 * sa.x / px);
        float wisp = da.a;
        if (fine_w > 0.0) {
            vec4 db = td_detail_noise(p3 / (b1 * 0.29) + 0.37);
            vec3 sb = 0.29 * sa;
            vec3 rb = 1.0 - (1.0 - db.rgb) * (1.0 - db.rgb);
            disp += dot((rb - 0.62) * sb, smoothstep(vec3(2.0), vec3(5.0), sb / px)) * fine_w;
            wisp = mix(wisp, da.a * 0.55 + db.a * 0.45, fine_w);
        }
        // (where two clouds meet, each billowed at its own scale, the billows die away towards
        // the surface between them, so that one cloud's lobes do not end against the other's in
        // a wall, a cut-off end or a plate)
        disp *= smoothstep(0.0, 0.25 * b1, side - td_cu_g2);
        disp = min(disp, 0.8 * td_cu_room);
        lobe_l = smoothstep(-0.45, 0.25, disp / sa.x);
        // (on a storm's trunk, a lobe's face turned from the sun is shaded: where the billows push
        // further out a little way towards the sun than here, this point lies in their lee; the
        // light march sees the shapes too coarsely for that, so it would only add grain)
        if (detail > 0.0 && trunk_k && td_sun.y > 0.0 && wa.x > 0.0) {
            vec4 dsun = td_detail_noise((p3 + td_sun * (0.3 * b1)) / b1);
            vec3 rs = 1.0 - (1.0 - dsun.rgb) * (1.0 - dsun.rgb);
            lee = smoothstep(-0.25, 0.6, rs.r - ra.r) * wa.x;
        }
        // the sides billowed right down to the base (a little less low down), so the base's edge
        // is lobed, not a smooth lens; the base itself flat, fraying into wisps a few tens of
        // metres deep
        wall = side + disp * mix(0.65, 1.0, smoothstep(0.0, 0.3, hh));
        float inside = min(wall, zb + (wisp - 0.55) * 60.0 * det);
        // crisp: from clear to dense within a few metres, never sharper than about two pixels
        // (sharper, the edge only sparkles from frame to frame)
        float ramp = max(7.0, mix(2.2, 1.8, smoothstep(600.0, 1000.0, best.z)) * px);
        body = td_saturate(inside / ramp);
        td_cloud_sd = inside - 0.5 * ramp;
    } else {
        // (the billows' mean, so that the coarse cloud, for the light and the shadows and far
        // away, is as big as the billowed one)
        float ramp = max(0.12 * best.z, 1.3 * px);
        body = td_saturate(best.x / ramp + 0.2);
        td_cloud_sd = best.x - 0.3 * ramp;
    }
    // a cloud only a pixel or so across is drawn as its mean over the pixel: soft, and thin enough
    // that it dims what lies behind about as much as the share of the pixel it covers (point
    // samples of it, full or empty from pixel to pixel, are a static of hard white specks)
    // (not for the light's march, whose long steps see shapes blurred to their length through a far
    // "pixel": a heap a kilometre or two across then lost nine tenths of its optical depth, and the base
    // and the shaded side of a big cloud were lit through it nearly as by the open sun; clouds-v4)
    float sub = td_light_march ? 0.0 : 1.0 - smoothstep(1.0, 4.0, best.z / px);
    if (sub > 0.0) {
        float thin = min(1.0, 2.0 / (TD_CLOUD_EXTINCTION * max(best.z, 100.0)));
        body = mix(body, 0.5 * smoothstep(-0.2, 0.2, td_cloud_x), sub) * pow(thin, sub);
    }
    // light scattered onward: dark creases and a darker base (its lowest hundred metres or so,
    // not a band of a tall cloud's height), bright domed tops
    float depth_p = 0.05 + pow(td_saturate(coarse), mix(0.5, 2.0, smoothstep(0.3, 0.85, hh)));
    depth_p = mix(depth_p, 1.0, 0.5) * mix(0.55, 1.0, lobe_l);
    // the base: darkest under the thick middle of a tall cloud (little light comes through it, and
    // the ground below lies in its shadow), lighter towards the rim, where light leaks in from the
    // sides, and under a thin cloud; mottled where the turrets above are thicker or thinner
    float top_m = z / max(hh, 1e-3);
    float bh = min(0.16 * top_m, 140.0);
    float vertical_p = 1.0;
    td_base = vec2(1.0, 0.0);
    if (z < bh + 20.0) {
        float under = smoothstep(0.0, 0.6, side / max(best.z, 1.0)) * smoothstep(150.0, 1800.0, top_m)
                    * (detail > 0.0 ? mix(0.7, 1.2, td_noise2(qs / 520.0, 14)) : 0.95);
        float vfloor = mix(0.5, 0.1, td_saturate(under));
        vertical_p = pow(td_saturate(td_remap(z, 0.0, bh, vfloor, 1.0)), 0.8);
        // (only the base itself, under the cloud: its sides are lit down to the base as the light
        // finds them, not banded dark along their foot, a plate under every cloud)
        vertical_p = mix(1.0, vertical_p, smoothstep(15.0, 90.0, wall));
        float near_base = 1.0 - smoothstep(20.0, bh + 20.0, z);
        td_base = vec2(mix(1.0, 0.35, td_saturate(under) * near_base), near_base);
    }
    td_inscatter = mix(1.0, td_saturate(depth_p) * vertical_p, 0.6);
    // (which way its surface faces, from where in the heap it lies: flanks below about half its height,
    // rounding over into the top above; the lobes' tops face up, the creases sideways)
    td_sky_vis = mix(0.55, 1.0, smoothstep(0.45, 0.95, hh) * mix(0.6, 1.0, lobe_l));
    // (a storm's trunk: its sunlit wall a little dimmer, its creases darker again, so its lobes
    // stand out on it; at full strength the wall is far past the eye's (the tonemap's) white, and
    // the creases between the lobes barely show)
    // (gently: deep, dark creases all over it made the wall a crag)
    if (trunk_k) td_inscatter *= mix(0.68, 0.92, smoothstep(0.1, 0.9, lobe_l));
    td_inscatter *= 1.0 - 0.3 * lee;
    if (cap > body) { td_inscatter = 1.0; td_sky_vis = 1.0; td_base = vec2(1.0, 0.0); td_cloud_sd = max(td_cloud_sd, td_cap_g); }
    return max(body, cap);
}

/*
    The low cloud and the towers at q (metres, moving with the clouds), height hm (metres above
    sea level), under grid cell w with layers l, read at world xz (blocks): heaped cloud
    (td_convective), stratocumulus as a layer of closed cells, stratus and nimbostratus as a sheet;
    arranged by the grid's organisation (td_organise).
*/
float td_low_cloud(vec2 q, vec2 xz, float hm, vec4 w, vec4 l, float detail) {
    float cover = w.r;
    td_inscatter = 1.0;
    td_sky_vis = 1.0;
    td_base = vec2(1.0, 0.0);
    if (cover < 0.01) return 0.0;
    float base = td_base_m();
    // drizzle falls from a low stratus deck: where it drizzles under a sheet, the deck's underside is
    // a little darker (the drizzle reads as coming from it, not from a veil of middle cloud)
    // (the base stays where it is: the march and the rain shafts find the deck by td_base_m's plane)
    float drizzle = smoothstep(0.03, 0.1, w.b) * (1.0 - smoothstep(0.22, 0.32, w.b))
                  * smoothstep(0.6, 0.92, l.r) * (1.0 - smoothstep(0.25, 0.6, w.g));
    float span = td_tropo_m() - base;
    float depth = max(w.g * span, 150.0);
    // a storm's trunk stands to the tropopause wherever the tops pass its threshold (the grid's tops
    // fall off round a storm over a cell or two: on the coarse far page that would round the
    // tower off into a cone well under its anvil)
    float tdepth = w.g > 0.5 ? span * mix(w.g, 0.97, smoothstep(0.56, 0.7, w.g)) : depth;
    float z = hm - base;
    // (the billows on the highest tops reach a little above the depth)
    // (a moist layer above towering cumulus: pileus caps over the rising towers, td_cu_size. The layer
    // must be within a few hundred metres' lift of saturation, about 90 % and more, or a middle layer
    // of some extent must stand there: at 72 % the air lifted over a tower stays clear)
    td_pileus_k = smoothstep(0.32, 0.42, w.g) * (1.0 - smoothstep(0.58, 0.66, w.g))
                * max(smoothstep(0.3, 0.6, l.g), smoothstep(0.88, 0.97, td_air().y));
    float zclip = max(depth, tdepth) * 1.06 + 60.0 + (td_pileus_k > 0.0 ? 450.0 : 0.0);
    // (near a storm the flanking line's towers stand taller than the tops here: up to 0.68 of the span;
    // they are clipped to their own depth below, not cut off flat at these tops)
    float zclip0 = w.g > 0.2 ? max(zclip, 0.72 * span) : zclip;
    if (z < 0.0 || z > zclip0) { td_cloud_sd = min(z, zclip0 - z); return 0.0; }
    // (a layer is thinner than heaps in the same air: stratocumulus a few hundred metres, as the
    // weather reckons a layer's depth, deeper where it rains; the heaps among it rise above it,
    // and from below its gaps show at a slant, not only overhead)
    float ldepth = min(depth, 300.0 + 500.0 * cover + 3200.0 * w.b * cover);
    float h = z / ldepth;
    float form = l.r;
    float tower = smoothstep(0.25, 0.6, w.g);       // vertical growth: congestus and cumulonimbus
    float storm = smoothstep(0.5, 0.85, w.g);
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
    vec4 o = td_anvils(xz);
    if (o.g + o.b + o.a > 0.01) {
        wind = td_wind(xz);
        org = td_organise(q, xz * td_mpb(), o, wind, depth, base);
    }

    float d = 0.0;
    if (heaped > 0.01) {
        // a storm's trunk: where the weather's cloud tops stand high (above about 0.6 of the way to
        // the tropopause) one massive tower rises from the base into the anvil, its walls along
        // that contour of the tops (metres inside it, from their slope), flaring a little as it
        // meets the anvil; the heaped clouds round it stay lower (towers stepping up to it; and on
        // the coarse far page, where the tops slope over a whole 5 km cell, not a cone of them)
        vec2 trunk = vec2(-1e4, 0.0);
        float cdepth = depth;
        if (w.g > 0.2) {
            float e = 700.0 / td_mpb();
            vec2 gr = vec2(td_sample(xz + vec2(e, 0.0)).g, td_sample(xz + vec2(0.0, e)).g) - w.g;
            float gl = length(gr);
            float slope = max(gl / 700.0, 1.5e-5);                          // per metre
            float thr = 0.62 - 0.08 * smoothstep(0.55, 0.9, z / span);
            // (metres out from the trunk's wall, and whether a storm stands within 12 km)
            float out_m = max((thr - w.g) / slope, 0.0);
            // (clouds-v4: a storm must really stand there, its tops past 0.55 some kilometres up the slope:
            // the slope alone, carried on 12 km, made any smooth rise of the tops a storm's flank, and a
            // congestus field's edge sprouted towers 6 km deep cut off flat at the column's top)
            vec2 gdir = gl > 1e-5 ? gr / gl : vec2(0.0);
            float probe = max(td_sample(xz + gdir * (4000.0 / td_mpb())).g, td_sample(xz + gdir * (9000.0 / td_mpb())).g);
            float near_s = smoothstep(0.55, 0.7, min(w.g + slope * 12000.0, max(w.g, probe) + 0.1))
                         * (1.0 - smoothstep(12000.0, 16000.0, out_m));
            if (w.g > 0.45 || (w.g > 0.3 && td_edge_fade(td_near_uv(xz)) < 1.0)) {
                float T = max(depth, tdepth);
                // the trunk is a cluster of towers some kilometres across (three to five in a
                // storm), merged: its wall bulges out round each and draws in between them, and
                // each is domed, lower away from its middle, some standing taller than others
                vec4 f1v = td_cells(q / 3500.0, 71, 1.0);
                float f1 = f1v.x;
                // (only round a storm's core, where the tops 2.5 km further in stand well above
                // the threshold: a lesser tower that only just reaches it stays a heap of the
                // lattice's, not a thin column)
                float g_in = gl > 1e-5 ? td_sample(xz + gr / gl * (2500.0 / td_mpb())).g : w.g;
                float firm = smoothstep(thr + 0.04, thr + 0.12, g_in);
                // and up its walls the rising thermals bulge out, a few kilometres each, stacked
                // one over another with deep creases between (the outline a heap of rounded towers,
                // not one smooth bell; their shadows on each other give the tower its relief)
                vec4 tb = td_detail_noise(vec3(q.x, z * 0.75, q.y) / 11000.0 + 0.53);
                float bub = 1.0 - (1.0 - tb.r) * (1.0 - tb.r);
                float side = (w.g - thr) / slope + 1500.0 * (0.45 - f1) + (bub - 0.62) * 1500.0 - 2500.0 * (1.0 - firm);
                // (each tower's top domed, its thermals pushing up through it too, and rounded off
                // into its wall over about a seventh of its height: no flat shelves; the whole
                // trunk's crown lower towards its walls, a dome, not a lid)
                float topd = T * (mix(0.84, 1.0, f1v.w) - 0.5 * min(f1 * f1, 0.4) + 0.12 * (bub - 0.62)
                                  - 0.1 * (1.0 - smoothstep(0.0, 6000.0, (w.g - thr) / slope))) - z;
                float kt = 0.15 * T;
                float ht = td_saturate(0.5 + 0.5 * (topd - side) / kt);
                trunk = vec2(mix(topd, side, ht) - kt * ht * (1.0 - ht), z / T);
                // round it the heaps stay lower (no legs of their own beside it)
                float near_t = smoothstep(0.0, 0.25, w.g + slope * 3000.0 - thr) * (1.0 - smoothstep(thr - 0.04, thr, w.g));
                cdepth = depth * (1.0 - 0.55 * near_t);
            }
            // the flanking line's towers: upshear of a storm (one stands downwind within 10 km),
            // where the weather's tops pass 0.43 of the span, each a tower of its own as tall as
            // the tops there, its wall along that contour (not a heap of the lattice's that
            // stops short of them)
            if (trunk.x < -2000.0 && w.g > 0.4 && w.g < thr) {
                vec2 ud = td_upper_dir() / td_mpb();
                float ahead = max(td_sample(xz + ud * 5000.0).g, td_sample(xz + ud * 10000.0).g);
                float fk = smoothstep(0.58, 0.66, ahead);
                if (fk > 0.0) {
                    float f1f = td_cells(q / 3000.0, 73, 1.0).x;
                    float sidef = (w.g - 0.43) / slope + 600.0 * (0.45 - f1f) - 3000.0 * (1.0 - fk);
                    trunk = vec2(min(sidef, depth * (1.0 - 0.25 * min(f1f * f1f, 0.45)) - z), z / depth);
                }
            }
            // except upshear (the side the wind aloft comes from): there the flanking line, big
            // towers a few kilometres across stepping up to the trunk, about 0.35, 0.5 and 0.7
            // of its height 12, 8 and 4 km out
            float upshear = gl > 1e-5 ? smoothstep(0.1, 0.6, dot(gr / gl, td_upper_dir())) : 0.0;
            float fl = upshear * near_s;
            if (fl > 0.0) {
                float flank = 0.95 * span * mix(0.72, 0.33, smoothstep(3000.0, 12000.0, out_m));
                cdepth = mix(cdepth, max(depth, flank), fl);
                org.w = max(org.w, 0.9 * fl);
            }
        }
        float zc2 = max(zclip, cdepth * 1.06 + 60.0 + (td_pileus_k > 0.0 ? 450.0 : 0.0));
        if (z > zc2 && trunk.x < -2000.0) { td_cloud_sd = zc2 - z; return 0.0; }
        d = td_convective(q, z, cdepth, c_h, tower, storm, detail, org, td_dir_of(wind), trunk);
    }
    float ins = td_inscatter;
    if (sc + st > 0.01 && c_l > 0.005 && h < 1.25) {
        float lc = min(c_l * org.y, 1.0);
        float shape = 0.0;
        float mid = 1.0;
        if (sc > 0.01) {
            // closed cells: rounded cells 1 to 3 km across, domed, some thicker than others, with
            // thin clear seams between (wider where the cover is less); as many of them as the
            // cover asks for, the rest of the sky clear
            // (over tens of kilometres the seams open and close, and the cover swings: here a solid
            // deck with only darker seams, there cells standing apart, or none)
            vec2 bend = td_noise2x2(q / 6000.0, 21) - 0.5;
            float open_m = smoothstep(0.25, 0.75, td_noise2(mat2(0.8, 0.6, -0.6, 0.8) * q / 17000.0, 23) * 0.7
                                                + td_noise2(mat2(0.28, -0.96, 0.96, 0.28) * q / 7000.0, 24) * 0.3);
            // lumpy, wavy walls (leaning with height), and lumps on the tops
            vec4 sw = td_shape(vec3(q.x, z * 0.6, q.y) / 3800.0 + 0.19);
            vec4 c = td_cells(q / 1900.0 + bend * 0.6 + (sw.gb - 0.5) * 0.45, 22, 0.8);
            float gap = mix(0.06, -0.04, smoothstep(0.6, 1.0, lc)) * (1.0 + 0.6 * bend.x) * mix(0.3, 1.5, open_m);
            // rounded cells, thinning towards the walls between them and into the corners
            mid = min(smoothstep(gap, gap + 0.45, c.y), smoothstep(1.2, 0.45, c.x));
            // each a pillow, thickest in its middle, some higher than others: domed on top, its
            // underside flatter (a lumpy base, not a lens)
            float vv = 2.0 * max(h, 0.0) / (mix(0.6, 1.0, c.w) * (0.8 + 0.4 * sw.r)) - 1.0;
            vv *= vv < 0.0 ? 0.6 : 1.0;
            float cell = max(smoothstep(0.0, 0.15, mid - 0.8 * vv * vv), 0.55 * (1.0 - open_m) * (1.0 - vv * vv));
            // (each cell there or not by its own hash, as many as the local cover asks for (a few
            // more where seams open between them): in a broken layer the gaps are whole cells
            // missing, which show from below at a slant too, not only seams overhead)
            float lcm = td_saturate(lc + (0.5 - open_m) * 0.9 * min(lc, 1.0 - lc));
            cell *= smoothstep(c.w - 0.08, c.w + 0.08, lcm * mix(1.3, 1.7, open_m));
            shape = cell * sc;
        }
        float stm = 0.5;
        if (st > 0.01) {
            vec4 s = td_shape_nt(vec3(q.x, z + 1777.0, q.y) / 26000.0, q / 70200.0);
            shape += (0.72 + 0.28 * s.r) * (1.0 - smoothstep(0.7, 1.0, h)) * st;
            // (how thick the sheet is here against its mean, over a few kilometres: its underside a
            // mottle of darker and lighter grey, where more or less light comes through)
            stm = s.r * 0.6 + td_noise2(q / 4200.0, 27) * 0.4;
        }
        shape /= max(sc + st, 1e-3);
        // (the base a little higher here and lower there, over some hundreds of metres)
        float hb = h;
        if (detail > 0.0 && h < 0.4 && shape > 0.0) {
            // (lumpy under stratocumulus; under a stratus sheet gentle swells, not cells)
            vec4 bn = td_detail_noise(vec3(q.x, z * 0.5, q.y) / mix(800.0, 2400.0, st) + 0.71);
            hb -= (mix(bn.g, bn.a, st) - 0.5) * mix(90.0, 60.0, st) / ldepth;
        }
        float bottom = smoothstep(0.0, mix(0.06, 0.18, st), hb);
        // (the cells fill their share of the sky by their number; the sheet by how much of it
        // stands above the threshold)
        float thr = mix(0.2, 1.0 - lc, st / max(sc + st, 1e-3));
        float layer = td_saturate(td_remap(shape * bottom, thr, 1.0, 0.0, 1.0)) * mix(0.6, 1.0, lc);
        if (layer > 0.0 && detail > 0.0) {
            vec4 dt = td_detail_noise(vec3(q.x, z, q.y) / mix(650.0, 3600.0, st));
            float fbm = dt.r * 0.625 + dt.g * 0.25 + dt.b * 0.125;
            // (a stratus' underside is near featureless, faintly mottled over kilometres: smooth noise,
            // gently, not the cellular billows of stratocumulus, which pocked it with bubbles)
            fbm = mix(fbm, dt.a, st);
            float erode = mix(fbm, 1.0 - fbm, td_saturate(h * 7.0));
            layer = td_saturate(td_remap(layer, erode * mix(0.4, 0.07, st) * detail, 1.0, 0.0, 1.0));
        }
        float lit = pow(td_saturate(td_remap(h, 0.0, 0.3, 0.35, 1.0)), 0.8) * mix(0.75, 1.0, mid);
        // (a stratus' underside: a darker grey than a stratocumulus' (an even sheet hundreds of metres
        // deep, no thin seams to let light through), mottled)
        float st_k = st / max(sc + st, 1e-3);
        lit *= mix(1.0, mix(0.55, 1.0, smoothstep(0.25, 0.75, stm)), st_k);
        ins = mix(ins, lit, layer / max(layer + d, 1e-4));
        if (layer > d) { td_cloud_sd = 1e4; td_base = vec2(1.0, 0.0); td_sky_vis = 1.0; }
        d = max(d, layer);
    }
    td_inscatter = ins * (1.0 - 0.25 * drizzle);
    return d;
}

/*
    Cloud and precipitation density at world position p (blocks): x cloud (0..1), y rain or
    snow (0..1). The low cloud, storm towers, their anvils and shelf clouds, and the rain shafts
    (the middle and high layers are drawn on their own, td_mid_cloud and td_high_cloud).

    deep_only 1: only deep cloud (towering storms, their anvils and shelf clouds) and the rain
    shafts, for packs that draw ordinary cumulus themselves; 0: every cloud from the base up.
    detail 0 is cheaper (shadows, far away). w and l return the grid's cell.
*/
// Distance (m) of the main march's sample: the 3D rain shafts fade out from 8 to 15 km, where the
// rain curtains (td_rain_curtains) take over. 0 elsewhere (shadows, other callers: no fade).
float td_ray_m = 0.0;

float td_under_k = 0.0;
vec2 td_density_cell(vec3 p, float deep_only, float detail, out vec4 w, out vec4 l) {
    td_inscatter = 1.0;
    td_under_k = 0.0;
    td_sky_vis = 1.0;
    td_base = vec2(1.0, 0.0);
    td_cloud_x = -1.0;
    td_cloud_sd = -1e4;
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
    vec2 off = td_noise2x2(qw, 9) - 0.5;
    vec2 xzw = p.xz + off * (2600.0 / mpb);
    w = td_sample(xzw);
    l = td_layers(xzw);
    float base = td_base_m();
    float span = max(td_tropo_m() - base, 1.0);
    float z = hm - base;                        // metres above the cloud base
    vec2 q = (p.xz - uCloudDriftXZ) * mpb;      // metres, moving with the clouds
    vec2 upper = td_upper_dir();
    float cloud = 0.0, rain = 0.0;

    // the low cloud and the towers (only the towers for packs with their own cumulus)
    float keep = mix(1.0, smoothstep(0.35, 0.55, w.g), deep_only);
    // (below the base, how far below it: the base is a plane, which the march finds by this)
    if (z <= 0.0) td_cloud_sd = z - 35.0;
    if (keep > 0.0 && z > 0.0) cloud = td_low_cloud(q, xzw, hm, w, l, detail) * keep;
    float low = keep > 0.999 ? cloud : -1.0;

    // the anvil (incus): spread downwind from a storm's top (worked out over the whole grid) and
    // flattened under the tropopause, thick where it grows out of the storm's trunk and thinning
    // downwind, a wedge, into translucent, fibrous ice (cirrus spissatus) streaked along the wind;
    // pouches (mammatus) hang from its underside near the storm, and an overshooting dome punches
    // above the deck over an updraught in the core
    if (z > 0.5 * span && z < span + 2200.0) {
        float a = td_anvils(p.xz).r;
        // (its upwind edge: the top runs on a kilometre or two further upwind than the underside, a
        // back-sheared lip thinning out (thin and short: half as dense over 1.5 km, where a denser lip
        // 2.5 km out stood over the tower as a white hood; clouds-v4), not a wall: the field's sharp
        // upwind edge, the same at every height, stood up as a cliff kilometres high)
        if (a < 0.5 && z > span - 1200.0)
            a = max(a, 0.5 * td_anvils(p.xz + upper * (1500.0 / mpb)).r * smoothstep(span - 1000.0, span - 300.0, z));
        float core = smoothstep(0.55, 0.85, w.g) * w.r;
        if (a > 0.01) {
            vec2 r = vec2(dot(q, upper), dot(q, vec2(-upper.y, upper.x)));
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
            float mam_k = smoothstep(0.08, 0.35, a) * (1.0 - smoothstep(0.1, 0.5, core));
            float profile = smoothstep(-0.12, 0.04, v) * (1.0 - smoothstep(0.72, 1.0 + 0.2 * (f2.a - 0.5) * (1.0 - mam_k), v));
            float dens = smoothstep(0.03, 0.5, aa) * profile;
            if (detail > 0.0 && dens > 0.0) {
                vec4 dt = td_detail_noise(vec3(r.x / 14000.0, z / 1500.0, r.y / 1100.0) + f1.gba * 0.2);
                float fbm = dt.r * 0.4 + dt.g * 0.3 + dt.a * 0.3;
                dens = td_saturate(td_remap(dens, (1.0 - fbm) * 0.55 * detail * (1.0 - 0.85 * mam_k * under), 1.0, 0.0, 1.0));
            }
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
            float pouches = 0.0;
            // (measured from an underside that does not change with height, the deck's mean one, and
            // cells of one size at every height: noise of height in either shears the pouches into
            // zigzags)
            float aw0 = smoothstep(0.3, 1.0, a);
            float below = (span - 0.92 * mix(250.0, 0.42 * span, aw0 * sqrt(aw0))) - z;
            if (mam_k > 0.01 && below > -200.0 && below < 900.0) {
                // (lobes 1.2 to 1.7 km across and 300 to 650 m deep: Schultz et al. 2006 give 1 to 3 km
                // and about 0.5 km)
                // (packed: round lobes wider than half their spacing, so each meets the next in a cusp
                // part way up, as photographed; lone discs with flat deck between read as holes punched in
                // it. Their depth changes smoothly over the deck, not from lobe to lobe, so neighbours
                // meet at one height, without steps)
                vec4 mc = td_cells(r / 1500.0, 41, 0.85);
                float rr = mc.x / 0.62;
                float hang = mix(300.0, 650.0, td_noise2(r / 6000.0, 42)) * mam_k;
                float inside = hang * sqrt(max(1.0 - rr * rr, 0.0)) - below;
                float there = 1.0;
                // (a lobe of cloud as dense as the underside it hangs from, its surface smooth and sharp
                // within some tens of metres (the pouches' edges are a sharp boundary of the sinking,
                // particle-laden air: Schultz et al. 2006), and joined smoothly to the underside: a
                // thinner pouch read as a dark hole punched in the deck, and its soft rim as specks)
                pouches = smoothstep(-30.0, 160.0, inside) * there;
                pouches *= mix(0.22, 0.85, smoothstep(0.15, 0.85, a)) * smoothstep(0.03, 0.5, a);
                if (pouches > 0.0) td_cloud_sd = max(td_cloud_sd, inside);
            }
            if (dens > cloud || pouches > 0.0) {
                td_inscatter = 1.0 - 0.35 * under * smoothstep(400.0, 2500.0, v * thick); td_sky_vis = 1.0;
                // (its underside and the pouches face the ground, which lights them at any height)
                td_under_k = max(under, step(1e-3, pouches));
            }
            cloud = max(cloud, max(dens, pouches));
        }
        // the overshooting top: a billowed dome a few kilometres wide over the trunk's updraught,
        // up to 1.5 km above the deck: where the tops stand high 2 km in from the trunk's walls
        // on every side (a broad storm, whose tops stand high 6 km out too, has its domes over
        // the middles of towers some 9 km apart)
        if (core > 0.2 && z > span - 400.0 && z < span + 2200.0) {
            // (inside the trunk by 2 km all round: the least of the tops 2 km off in eight
            // directions, and 3.2 km in all round: the updraught's core, round, not a square)
            float e = 2000.0 / mpb;
            float inner = 1.0, deep = 1.0;
            for (int k = 0; k < 8; k++) {
                vec2 dk = vec2(cos(float(k) * 0.7853982), sin(float(k) * 0.7853982));
                inner = min(inner, td_sample(xzw + dk * e).g);
            }
            float upd = smoothstep(0.62, 0.85, inner);
            if (upd > 0.0) {
                for (int k = 0; k < 8; k++) {
                    vec2 dk = vec2(cos(float(k) * 0.7853982 + 0.39), sin(float(k) * 0.7853982 + 0.39));
                    deep = min(deep, td_sample(xzw + dk * (1.6 * e)).g);
                }
                upd = 0.55 * upd + 0.45 * smoothstep(0.62, 0.85, deep);
            }
            // the domes: one over each updraught (the points of a 9 km cellular field that fall in
            // the core), round, 2.5 to 3.5 km in radius, rising from the anvil's top to 1.5 to
            // 2.1 km over it (a bump on the skyline from far off), billowed at the trunk's scale
            vec4 dc = upd > 0.0 ? td_cells(q / 9000.0, 61, 1.0) : vec4(1.0);
            float rd = mix(2500.0, 3500.0, dc.w);
            float dome = sqrt(td_saturate(1.0 - (dc.x * 9000.0 / rd) * (dc.x * 9000.0 / rd)));
            if (upd > 0.0 && dome > 0.0) {
                float hd = upd * mix(1500.0, 2100.0, fract(dc.w * 7.3));
                vec4 s = td_detail_noise(vec3(q.x, z * 1.2, q.y) / 2600.0 + 0.27);
                float bill = 1.0 - (1.0 - s.r) * (1.0 - s.r);
                float top = span + hd * dome + (bill - 0.6) * 500.0 * dome;
                float od = td_saturate((top - z) / 60.0);
                if (od > cloud) {
                    // (shaded by how its surface faces the sun, from its slope towards the sun:
                    // its flank turned away darker, its top and sunward flank full; its foot,
                    // where it rises out of the anvil, as the anvil, so no ring is drawn round it)
                    float lit = 1.0;
                    if (detail > 0.0 && td_sun.y > 0.0) {
                        float sl = length(td_sun.xz);
                        vec2 sd2 = sl > 1e-4 ? td_sun.xz / sl : vec2(1.0, 0.0);
                        float d2 = td_cells((q + sd2 * 300.0) / 9000.0, 61, 1.0).x * 9000.0 / rd;
                        float slope_s = hd * (sqrt(td_saturate(1.0 - d2 * d2)) - dome) / 300.0;
                        lit = smoothstep(0.0, 0.6, (td_sun.y - slope_s * sl) / sqrt(1.0 + slope_s * slope_s));
                    }
                    td_inscatter = mix(1.0, mix(0.78, 1.0, lit), smoothstep(span, span + 150.0, z));
                }
                cloud = max(cloud, od);
            }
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
            cloud = max(cloud, s * d * tiers);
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
        if (deep_only < 0.5 && below < 350.0 && l.r > 0.6) {
            float scud = smoothstep(0.62, 0.85, n4.g) * (1.0 - smoothstep(120.0, 350.0, below)) * smoothstep(0.0, 60.0, below);
            cloud = max(cloud, scud * w.b * 0.6);
        }
    }
    if (cloud > low + 1e-4) { td_cloud_sd = 1e4; td_base = vec2(1.0, td_under_k); }
    return vec2(cloud, rain);
}

vec2 td_density(vec3 p, float deep_only, float detail) {
    vec4 w, l;
    return td_density_cell(p, deep_only, detail, w, l);
}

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
    The elements of an altocumulus layer at q (metres, moving with the layer): rounded masses sp
    metres apart (about 1 to 5 degrees across seen high in the sky, WMO 2017), on a jittered grid
    turned along the shear sd and, where the shear is strong, drawn out across it into rolls
    (undulatus: stretch > 1). x the distance from the element's middle in its own radius (0 in
    the middle, 1 at its rim; the radius differs from element to element, and the rim is lumpy), y
    a hash of the element.
*/
vec2 td_ac_cells(vec2 q, vec2 sd, float stretch, float sp, float merge) {
    vec2 r = vec2(dot(q, sd), dot(q, vec2(-sd.y, sd.x)) / stretch) / sp;
    vec2 bend = td_noise2x2(q / (4.0 * sp), 26) - 0.5;
    vec4 c = td_cells(r + bend * 0.6, 27, 0.9);
    // (where the cover is high the elements grow into one another, joined masses with dark seams,
    // as cellular convection's cells close up (Agee 1987); where it is low, apart)
    float rad = mix(0.28, 0.5, fract(c.w * 5.17)) * mix(1.0, 1.3, merge);
    // (no element reaches into the next: within the wall between them at most; its rim lobed and
    // torn at two scales, not a disc)
    float rr = c.x / rad * (1.0 + 0.7 * (td_noise2(q / (0.3 * sp), 25) - 0.5) + 0.35 * (td_noise2(q / (0.12 * sp), 24) - 0.5));
    return vec2(max(rr, 1.0 - smoothstep(0.0, mix(0.12, 0.06, merge), c.y)), c.w);
}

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

float td_mid_cloud(vec2 q, vec2 qs, float hm, vec4 w, vec4 l, float detail) {
    float z = hm - td_mid_base_m();
    td_mid_k = TD_MID_EXTINCTION;
    td_mid_ice = 0.0;
    td_mid_lit = 1.0;
    td_mid_sheet = 0.0;
    if (z < -TD_MID_VIRGA || z > TD_MID_THICK) return 0.0;
    vec2 wd = td_upper_dir(), wp = vec2(-wd.y, wd.x);
    float d = 0.0;
    float cover = l.g;
    if (cover > 0.01) {
        vec4 air = td_air();
        // the shear through the layer (the wind aloft against the middle layer's; below it, the
        // middle layer's against the low wind)
        vec2 sv = uCloudUpperWind - td_mid_wind();
        float sl = length(sv);
        vec2 sd = sl > 0.5 ? sv / sl : wd;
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
        float sp = mix(380.0, 720.0, td_noise2(q / 23000.0, 28));
        // (elements under a few pixels are drawn as their mean: a patch's even sheen, not salt)
        // rolls across the shear where it is strong: 4 m/s per km is about 8 m/s across the layer
        float stretch = 1.0 + 1.6 * smoothstep(6.0, 16.0, sl);
        // (by their narrow side: far off, rows of long thin elements are a fan of lines converging on the
        // horizon, which a patch's even sheen replaces sooner)
        float kel = td_view_m > 0.0 ? smoothstep(3.0, 1.5, 0.0019 * td_view_m * stretch / (0.4 * sp)) : 1.0;
        float big = smoothstep(0.2, 0.8, td_noise2(q / 21000.0, 13));
        float patchy = cover * (0.55 + 0.9 * big);
        // mid-level instability: from the air over the player, and where the cell's cumulus tower
        // through the middle levels
        float tower = smoothstep(0.3, 0.55, w.g) * (1.0 - smoothstep(0.6, 0.8, w.g));
        float castl = max(smoothstep(4.0, 3.0, air.x) * smoothstep(0.55, 0.8, air.y), 0.8 * tower)
                   * (1.0 - sheet);
        if (z >= 0.0) {
            float h = z / thick;
            // altocumulus: the elements, some there and some not (as many as the cover asks for);
            // each a domed puff over a flatter base, 100 to 300 m deep, some deeper than others
            // (under a whole sheet the elements do not show: not worked out)
            // (in groups and rafts some elements across, with gaps between, not a polka-dot sheet of
            // elements each there or not at random: the cells of a convecting layer organise on a few
            // times their own spacing, mesoscale cellular convection; Agee 1987)
            float clus = td_noise2(q / (3.2 * sp), 23) * 0.7 + td_noise2(q / (9.0 * sp), 22) * 0.3;
            float pc = patchy * 1.25 * mix(0.2, 1.9, smoothstep(0.25, 0.75, clus));
            vec2 e = kel > 0.0 && sheet < 0.99 ? td_ac_cells(q, sd, stretch, sp, smoothstep(0.5, 0.95, pc)) : vec2(0.6, 0.5);
            float there = kel > 0.0 ? smoothstep(e.y - 0.12, e.y + 0.12, pc) : 1.0;
            float ztop = mix(110.0, 300.0, fract(e.y * 7.31));
            float u = z / ztop;
            float rr2 = e.x * e.x;
            float dome = ztop * sqrt(max(1.0 - rr2, 0.0)) - z;
            // (a soft rim: thin at the edge, so an element is translucent there and dense in the middle)
            float acv = smoothstep(-20.0, 60.0, dome) * smoothstep(1.0, 0.55, e.x) * there;
            // (the mean of a patch of them: the share of the sky they cover, about their cover's,
            // thinning up through the elements' depth)
            acv = mix(0.55 * td_saturate(patchy * 1.25) * (1.0 - smoothstep(60.0, 260.0, z)), acv, kel);
            // castellanus: on some of the elements a turret rising 250 to 700 m from its middle,
            // narrowing upwards, rounded at the top
            if (castl > 0.01 && z > 0.4 * ztop && there > 0.0) {
                float ht = castl * mix(250.0, 700.0, fract(e.y * 13.7)) * step(fract(e.y * 3.71), 0.6 * castl + 0.15);
                float rt = e.x / 0.75;
                float tur = 0.5 * ztop + ht * sqrt(max(1.0 - rt * rt, 0.0)) - z;
                acv = max(acv, smoothstep(-20.0, 70.0, tur) * smoothstep(1.0, 0.7, rt) * there);
            }
            float asn = td_noise2(q / 33000.0, 14);
            float as = (0.55 + 0.45 * asn) * smoothstep(0.0, 0.2, h) * (1.0 - smoothstep(0.65, 1.0, h)) * cover;
            if (sheet > 0.01 && as > 0.0 && !td_mid_coarse) {
                // its underside uneven and faintly striated along the wind aloft (fall streaks
                // smoothed out in the sheet), not a flat ceiling
                vec2 r = vec2(dot(q, wd), dot(q, wp));
                vec4 st = td_shape_nt(vec3(r.x / 9000.0, z / 2400.0 + 0.31, r.y / 1500.0), q / 9000.0);
                as *= mix(0.75, 1.15, st.r) * smoothstep(0.0, 0.25, h - 0.12 * (st.g - 0.5));
            }
            d = mix(acv, as, sheet);
            if (detail > 0.0 && d > 0.0) {
                vec4 dt = td_detail_noise(vec3(q.x, z, q.y) / mix(420.0, 1200.0, sheet));
                d = td_saturate(td_remap(d, (1.0 - dt.g) * mix(0.3, 0.2, sheet) * detail, 1.0, 0.0, 1.0));
            }
            // Kelvin-Helmholtz billows on the top: breaking waves across the shear, their crests
            // leaning over downstream; in patches some tens of kilometres across
            // (a continuous layer's top: an altostratus, or altocumulus where it closes into a sheet)
            // (a train of them lasts some minutes and spans a few to ten crests, in a few patches; each
            // crest a segment some wavelengths long, not a line ruled across the sky; far off, where the
            // crests seen at a slant crowd to under some ten pixels apart, they are left out: a dense,
            // regular fan of lines converging on the horizon; clouds-v4, from 3 to 7 pixels)
            float kh = smoothstep(2.2, 1.0, air.z) * smoothstep(0.55, 0.9, max(patchy, sheet))
                     * smoothstep(0.62, 0.8, td_noise2(q / 26000.0, 29));
            float lam = mix(1600.0, 2600.0, td_noise2(q / 40000.0, 30));
            if (td_view_m > 0.0) kh *= smoothstep(8.0, 20.0, lam * 3000.0 / (0.0019 * td_view_m * td_view_m));
            if (kh > 0.01) {
                float top = mix(ztop * 0.8, 0.75 * thick, sheet);
                float amp = min(0.32 * lam, TD_MID_THICK - top);
                float zr = (z - top) / amp;
                if (zr > -0.2 && zr < 1.0) {
                    float x = dot(q, sd) / lam + 0.35 * td_noise2(q / (3.0 * lam), 31);
                    float f = fract(x - 0.22 * max(zr, 0.0) * max(zr, 0.0));
                    float crest = smoothstep(0.0, 0.6, f) * (1.0 - smoothstep(0.72, 0.86, f));
                    // (each crest its own height, and broken along its length)
                    float ci_h = fract(sin(floor(x) * 12.9898 + 4.1) * 43758.55);
                    float seg = smoothstep(0.35, 0.6, td_noise2(vec2(x * 0.7, dot(q, vec2(-sd.y, sd.x)) / (2.5 * lam)), 33));
                    float bill = smoothstep(0.0, 0.15, crest * mix(0.45, 1.0, ci_h) - max(zr, 0.0)) * kh * seg;
                    d = max(d, bill * mix(0.7, 1.0, sheet));
                }
            }
            // (an altostratus' ice: optical depth about 2 to 6 straight up, translucidus, the sun as
            // through ground glass; 10 to 20 over steady rain, opacus)
            td_mid_k = mix(mix(0.024, 0.016, ice), mix(mix(0.0018, 0.0055, asn), 0.011, steady), sheet);
            td_mid_ice = mix(ice, max(ice, 0.6), sheet);
            td_mid_sheet = sheet;
            td_mid_lit = mix(0.65, 1.0, smoothstep(0.0, 0.6, mix(u, h, sheet)));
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
                float clus = td_noise2((q + lag) / (3.2 * sp), 23) * 0.7 + td_noise2((q + lag) / (9.0 * sp), 22) * 0.3;
                float pc = patchy * 1.25 * mix(0.2, 1.9, smoothstep(0.25, 0.75, clus));
                vec2 e = td_ac_cells(q + lag, sd, stretch, sp, smoothstep(0.5, 0.95, pc));
                float there = smoothstep(e.y - 0.12, e.y + 0.12, pc);
                // (only the older elements shed: about half)
                float sheds = step(fract(e.y * 5.37), 0.55);
                vec2 lq = q + lag;
                float fib = td_noise2(vec2(dot(lq, vec2(-sd.y, sd.x)) / 90.0, D / 1400.0), 32);
                float fall = exp(-D / 520.0) * (1.0 - smoothstep(0.6, 1.0, D / TD_MID_VIRGA));
                d = virga * there * sheds * smoothstep(0.85, 0.4, e.x) * fall * mix(0.35, 1.0, fib) * 0.8;
                td_mid_k = 0.004;
                td_mid_ice = 1.0;
                td_mid_lit = 0.9;
            }
        }
    }
    float lens = l.a;
    if (lens > 0.01 && z >= 0.0) {
        vec2 r = vec2(dot(qs, wd), dot(qs, wp));
        vec4 n = td_shape(vec3(r.x / 30000.0, 0.61, r.y / 75000.0));
        float foot = smoothstep(0.92 - 0.35 * lens, 1.0 - 0.15 * lens, n.r * 0.8 + n.g * 0.2);
        // in trapped lee waves the lenses line up along the crests, across the wind
        vec4 o = td_anvils(qs / td_mpb());
        if (o.a > 0.01) {
            float crest = td_lee_crests(qs, td_wind(qs / td_mpb()));
            float band = smoothstep(0.45, 0.9, crest) * smoothstep(0.3, 0.6, n.g * 0.5 + n.b * 0.5 + 0.25 * lens);
            foot = mix(foot, max(foot * 0.5, band * min(1.0, 0.4 + lens)), o.a);
        }
        // (their rims torn and wispy where the wave's crest only just lifts the air to saturation, the
        // edge's moisture uneven over a kilometre or two, not a ruled ellipse)
        foot += (td_noise2(r / vec2(2600.0, 1300.0), 88) - 0.5) * 0.16;
        // stacked plates (pile d'assiettes): the wave lifts moist and drier layers of the airstream alike
        // and only the moist ones condense at the crest, so a deep wave cloud is a pile of lenses with
        // clear gaps between towards their rims, smaller up the pile (WMO Atlas); (no thinner than about
        // 250 m: thinner plates are found by the march's steps at random, a speckle)
        float dl = 0.0;
        for (int k = 0; k < 3; k++) {
            float size = foot - 0.3 * float(k) + 0.05 * (fract(n.b * 7.3 + float(k) * 0.37) - 0.5);
            if (size <= 0.0) break;
            float half_thick = 250.0 * sqrt(size);
            float zc = z - 480.0 - float(k) * 540.0;
            dl = max(dl, (1.0 - smoothstep(0.55 * half_thick, half_thick, abs(zc))) * min(1.0, 1.6 * size));
        }
        if (dl > d) { td_mid_k = TD_MID_EXTINCTION; td_mid_ice = 0.0; td_mid_lit = 1.0; }
        d = max(d, dl);
    }
    return d;
}

// The size of a pixel where the ray meets the high cloud (metres, along the ray's slant; set by
// td_add_high, 0 otherwise): fibres finer than a couple of pixels are drawn as their mean.
float td_high_px = 0.0;

// A noise of the high cloud at p (one feature per unit) that fades to its mean, 0.5, once its features
// are under about two pixels (feature: their size, metres).
float td_high_noise(vec2 p, int salt, float feature) {
    float k = td_high_px > 0.0 ? smoothstep(2.5, 1.0, td_high_px / feature) : 1.0;
    return k > 0.0 ? mix(0.5, td_noise2(p, salt), k) : 0.5;
}

/*
    Cirrus uncinus at q (metres, moving with the high cloud): tufts (generating cells, where the ice
    forms in a little convection; Heymsfield 1975) with the ice falling from them in a trail. It falls
    into slower air (the shear sd, unit, points from the slower air to the faster), so the trail
    lags behind the head along -sd, and it bends as it falls into air that turns (Ludlam 1948): a
    comma, its tail some kilometres long. Cells 14 km along the shear and 4.5 km across, one tuft in
    some of them (density: how many). x the optical depth's share, 0..1.
*/
float td_uncinus(vec2 q, vec2 sd, float density) {
    vec2 ab = vec2(dot(q, -sd), dot(q, vec2(-sd.y, sd.x))) / vec2(14000.0, 4500.0);
    vec2 c0 = floor(ab);
    float v = 0.0;
    for (int k = 0; k < 9; k++) {
        vec2 c = c0 + vec2(float(k % 3 - 1), float(k / 3 - 1));
        vec4 h = td_hash4(vec3(c, 91.0));
        if (h.w > density) continue;
        vec2 head = c + vec2(0.1 + 0.3 * h.x, 0.25 + 0.5 * h.y);
        float len = 0.22 + 0.25 * h.z;                        // the trail's length (cells along: 3 to 6.5 km)
        float u = (ab.x - head.x) / len;
        if (u < -0.06 || u > 1.0) continue;
        float uu = max(u, 0.0);
        // the trail hooks one way or the other as it falls into turning air, more and more along
        // its length (Ludlam 1948): straight off the head, curled at its end
        float bend = (h.x < 0.5 ? -1.0 : 1.0) * mix(0.2, 0.45, h.y);
        float bc = head.y + bend * uu * uu;
        float ww = mix(0.05, 0.14, sqrt(uu));                 // a few hundred metres, fanning out as it falls
        float across = (ab.y - bc) / ww;
        if (abs(across) > 3.5 && u > 0.15) continue;
        // the trail: a few parallel fall streaks (ice of different sizes falls at different speeds),
        // fibrous along it and fading as the ice sublimates
        float along_m = u * len * 14000.0;
        float strands = 1.0 - abs(2.0 * td_high_noise(vec2(along_m / 6000.0, across * 1.3) + c * 7.0, 66, 0.3 * ww * 4500.0) - 1.0);
        strands *= strands;
        float tail = pow(1.0 - uu, 1.6) * exp(-0.6 * across * across) * mix(0.15, 1.0, strands)
                   * smoothstep(0.0, 0.08, u);
        // the head: a small dense tuft, a short ragged hook across the trail (the generating cell's
        // top, some hundreds of metres; Heymsfield 1975), not a round ball
        float hx = along_m / 450.0;
        float hy = (ab.y - head.y) * 4500.0;
        float hk = hy / 900.0;
        float arc = hx + 0.8 * bend * hk * hk;                 // (curled towards the trail's side)
        float tuft = exp(-arc * arc - 0.8 * hk * hk * hk * hk) * mix(0.4, 1.0, td_high_noise(q / 220.0 + c * 3.0, 72, 220.0));
        v = max(v, max(tail, 0.85 * tuft));
    }
    return v;
}

/*
    The high cloud over q (metres, moving with the clouds): x its optical depth straight up, y how
    much of it is a smooth veil (cirrostratus, whose smooth crystals make the halos). By the air it
    is in:
      cirrus fibratus: patches of thin fibres drawn out along the wind aloft, broken along their
        length, gently curved; no tufts (little shear);
      cirrus uncinus: commas, a tuft with a falling trail (td_uncinus), where the wind aloft
        outruns the middle layer's (shear over about 6 m/s, all of them over 18);
      cirrus spissatus: dense patches where the cover is high (greyish against the sun);
      cirrostratus: a veil over the whole sky where the cover is near full, faintly fibrous;
      cirrocumulus: small ripples in patches;
      Kelvin-Helmholtz billows: where the 500-250 hPa layer's bulk Richardson number is low, the
        cirrus in a patch is combed into regular bands across the shear.
*/
vec2 td_high_cloud(vec2 q, vec4 l) {
    float cover = l.b;
    if (cover < 0.01) return vec2(0.0);
    vec2 wd = td_upper_dir(), wp = vec2(-wd.y, wd.x);
    vec2 sv = uCloudUpperWind - td_mid_wind();
    float sl = length(sv);
    vec2 sd = sl > 0.5 ? sv / sl : wd;
    float hook = smoothstep(6.0, 18.0, sl);
    float kf0 = td_high_px > 0.0 ? smoothstep(3.0, 1.0, td_high_px / 400.0) : 1.0;
    // (a slow bend across the wind, a few kilometres over tens: the fibres curve, they do not
    // marble)
    vec2 bend = td_noise2x2(q / 70000.0, 61) - 0.5;
    vec2 r = vec2(dot(q, wd), dot(q, wp)) + vec2(0.0, bend.x * 9000.0 + bend.y * 0.12 * dot(q, wd));
    // the patches: as much of the sky as the cover asks for, in sheets tens of kilometres across,
    // drawn out along the wind aloft (far off, bands along the horizon, not discs)
    // (thin cover comes in narrow streaks, long along the wind: a few small, round-ish patches seen far
    // off at a slant were flat discs, saucers along the horizon)
    float ck = smoothstep(0.1, 0.5, cover);
    vec2 rp = r / vec2(mix(50000.0, 60000.0, ck), mix(9000.0, 22000.0, ck));
    float rc = 1.0 - abs(2.0 * td_noise2(vec2(r.x / 40000.0, r.y / 2600.0), 60) - 1.0);
    float pat = td_noise2(rp, 62) * 0.6 + td_noise2(rp * 2.7 + 3.1, 63) * 0.3 + td_high_noise(q / 5000.0, 67, 5000.0) * 0.1
              + 0.22 * (rc * rc - 0.33);
    float thr = 1.0 - 1.2 * cover;
    // (ragged edges near, where the fibres show; soft far away, where a patch is a sheen)
    float present = smoothstep(thr - mix(0.15, 0.05, kf0), thr + mix(0.3, 0.18, kf0), pat);
    // fibres: hair-like filaments along the wind, some hundred metres apart and kilometres long (the
    // ridges of a noise drawn out along the wind), denser in some parts of a patch than others and
    // breaking off along their length; far away, where they are under a couple of pixels, their mean
    float kf = td_high_px > 0.0 ? smoothstep(2.5, 1.0, td_high_px / 120.0) : 1.0;
    float ka = td_high_px > 0.0 ? smoothstep(2.5, 1.0, td_high_px / 350.0) : 1.0;
    float fa = td_noise2(vec2(r.x / 25000.0, r.y / 3000.0), 66);
    float brk = td_noise2(vec2(r.x / 14000.0, r.y / 1800.0), 68);
    // (the fibres fork and join and splay: each is a trail of ice falling from a generating cell, and
    // the crystals of different sizes fall at different speeds through the shear, so the trails from
    // one cell spread apart below it and run into the next ones' (Heymsfield 1975); drawn as the
    // fibres bent across the wind by an offset that changes across them over a few fibre spacings,
    // not parallel lines ruled along it)
    float fw = (td_noise2(vec2(r.x / 11000.0, r.y / 2600.0), 72) - 0.5) * 1400.0
             + (kf > 0.0 ? (td_noise2(vec2(r.x / 4000.0, r.y / 900.0), 73) - 0.5) * 420.0 * kf : 0.0);
    float ra = 1.0 - abs(2.0 * td_noise2(vec2(r.x / 18000.0, (r.y + fw) / 700.0), 64) - 1.0);
    float rb = 1.0 - abs(2.0 * td_noise2(vec2(r.x / 9000.0, (r.y + fw) / 240.0), 65) - 1.0);
    ra *= ra; ra *= ra;
    rb *= rb * rb; rb *= rb;
    float fil = mix(0.2, ra, ka) * 0.65 + mix(0.12, rb, kf) * 0.6;
    // (far off, where the fibres are their mean, the patch is still streaked along the wind, not a smooth lens)
    float far_st = mix(0.35 + 0.9 * rc * rc, 1.0, ka);
    // (thin cover: wisps broken often along their length, not unbroken lines ruled across the sky)
    float fib = (0.18 * fa * mix(0.3, 1.0, ck) + fil * mix(0.5, 1.5, fa)) * smoothstep(mix(0.4, 0.15, ck), mix(0.75, 0.55, ck), brk + 0.25 * fa) * mix(0.45, 1.3, rc) * present * far_st;
    // the commas, in the patches and a little beyond them (far away, their mean)
    float unc = 0.0;
    if (hook > 0.01) {
        float dens = mix(0.35, 0.85, cover) * hook;
        float ku = td_high_px > 0.0 ? smoothstep(2.5, 1.0, td_high_px / 500.0) : 1.0;
        unc = (ku > 0.0 ? mix(0.12 * dens, td_uncinus(q, sd, dens), ku) : 0.12 * dens) * smoothstep(thr - 0.2, thr + 0.1, pat);
    }
    // (where the shear makes commas, they are the cirrus: separate hooks with clear sky between, not
    // commas laid over a sheet of fibres, which reads as fibratus)
    float ci = max(fib * (1.0 - 0.85 * hook), unc);
    // spissatus: where the cover is high, dense in the patches' cores
    float spis = smoothstep(0.45, 0.85, cover) * smoothstep(thr + 0.2, thr + 0.45, pat) * mix(0.5, 1.0, fa);
    ci = max(ci, 1.6 * spis);
    // Kelvin-Helmholtz bands across the shear, sharp-crested, a few kilometres apart
    float kh = smoothstep(2.2, 1.0, td_air().w) * smoothstep(0.55, 0.75, td_noise2(q / 30000.0, 69));
    // (not where the bands, seen at a slant, crowd to a few pixels apart: a fan of lines on the horizon)
    if (td_high_px > 0.0) kh *= smoothstep(3.0, 7.0, 2500.0 / td_high_px);
    if (kh > 0.01) {
        float x = dot(q, sd) / mix(2500.0, 4000.0, td_noise2(q / 50000.0, 70)) + 0.3 * td_noise2(q / 9000.0, 71);
        float f = fract(x);
        float band = smoothstep(0.0, 0.5, f) * (1.0 - smoothstep(0.6, 0.75, f));
        ci = mix(ci, max(ci, present * 0.9) * band, kh);
    }
    // the veil, near full cover; faint fibres in it
    float veil = smoothstep(0.6, 0.95, cover) * (0.4 + 0.3 * fa);
    vec4 c = td_shape_nt(vec3(q / 2400.0, 0.27), q / 8000.0);
    float spot = smoothstep(0.62, 0.8, td_shape(vec3(q / 50000.0, 0.91)).g) * cover;
    float cc = td_saturate(td_remap(c.a * 0.7 + c.b * 0.3, 1.0 - 0.7 * spot, 1.0, 0.0, 1.0)) * spot;
    if (td_high_px > 0.0) cc = mix(cc, 0.35 * spot, smoothstep(150.0, 500.0, td_high_px));
    return vec2((max(ci, veil) + 0.8 * cc) * TD_HIGH_DEPTH, veil / max(max(ci, veil), 1e-3) * smoothstep(0.6, 0.95, cover));
}

// Extinction (per block) for a density from td_density; snow (cold) blocks more light than rain.
float td_extinction(vec2 d, float celsius) {
    float snow = 1.0 - td_lstep(-1.0, 2.0, celsius);
    return (d.x * TD_CLOUD_EXTINCTION + d.y * TD_RAIN_EXTINCTION * (1.0 + 1.5 * snow)) * td_mpb();
}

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
    float od = 0.0;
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
            float a = mb + (i == 0 ? 150.0 : 1000.0);
            vec3 s = p + light_dir * ((td_y(a) - p.y) / light_dir.y);
            vec4 w = td_sample(s.xz), l = td_layers(s.xz);
            vec2 q = (s.xz - uCloudDriftMidXZ) * mpb;
            od += td_mid_cloud(q, s.xz * mpb, a, w, l, 0.0) * td_mid_k * (i == 0 ? 300.0 : 1500.0) / light_dir.y;
        }
    }
    // the high cloud
    float hh = td_high_m();
    if (hm0 < hh) {
        vec3 s = p + light_dir * ((td_y(hh) - p.y) / light_dir.y);
        od += td_high_cloud((s.xz - uCloudDriftHighXZ) * mpb, td_layers(s.xz)).x / max(light_dir.y, 0.1);
    }
    td_lod = saved_lod;
    // light scattered forwards through the cloud still arrives in part
    return exp(-0.4 * od);
}

/*
    The higher layers' shade on cloud below them: of the direct light from light_dir, x what still
    comes straight through the middle layer (with_mid) and the high cloud above p, y what they pass
    on scattered (light from the grey underside of an altostratus deck, from all over the sky above).
    (1, 0) with nothing above. A thick deck turns the heaps under it from sunlit white to flat grey,
    a thin veil only dims them a little. Two-stream total transmission of a layer of optical depth
    od, forward-peaked (g 0.85): 1 / (1 + 0.75 od (1 - g)); the direct share as for the ground's
    shadow (exp(-0.4 od), the forward scattering counted in it).
*/
vec2 td_upper_shade(vec3 p, vec3 light_dir, bool with_mid) {
    if (!td_active() || td_light_down(light_dir)) return vec2(1.0, 0.0);
    float grazing = td_grazing(light_dir.y);
    light_dir = td_shade_dir(light_dir);
    float mpb = td_mpb();
    float hm0 = td_alt(p.y);
    float od = 0.0;
    float saved_lod = td_lod;
    td_lod = max(td_lod, 1.0);
    float mb = td_mid_base_m();
    if (with_mid && hm0 < mb) {
        // (one sample low in the layer, for an altocumulus' elements and the sheet of an altostratus
        // alike: its depth through the sheet, deeper where the cover is thick)
        float a = mb + 250.0;
        vec3 s = p + light_dir * ((td_y(a) - p.y) / light_dir.y);
        vec4 w = td_sample(s.xz), l = td_layers(s.xz);
        if (l.g + l.a >= 0.01) {
            vec2 q = (s.xz - uCloudDriftMidXZ) * mpb;
            od += td_mid_cloud(q, s.xz * mpb, a, w, l, 0.0) * td_mid_k * mix(350.0, 1600.0, smoothstep(0.6, 0.92, l.g)) / light_dir.y;
        }
    }
    float hh = td_high_m();
    if (hm0 < hh) {
        vec3 s = p + light_dir * ((td_y(hh) - p.y) / light_dir.y);
        vec4 l = td_layers(s.xz);
        if (l.b >= 0.01) od += td_high_cloud((s.xz - uCloudDriftHighXZ) * mpb, l).x / max(light_dir.y, 0.1);
    }
    td_lod = saved_lod;
    float direct = exp(-0.4 * od);
    float total = 1.0 / (1.0 + 0.1125 * od);
    // (what a level layer passes on scattered is fed by the light crossing its top: little under a grazing sun)
    return vec2(direct, max(total - direct, 0.0) * grazing);
}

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
    return vec3(p) * (1.0 - 0.12 * halo) + halo * (0.35 * r22 + 0.06 * r46);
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

// Adds a stretch of cloud (light scattered inside it, its transmittance) to what lies in front.
void td_add(inout TdClouds r, inout float weight, inout float weighted, vec3 scattering, float transmittance, float t) {
    float hit = r.transmittance * (1.0 - transmittance);
    r.scattering += r.transmittance * scattering;
    weighted += hit * t;
    weight += hit;
    r.transmittance *= transmittance;
}

// Haze between the viewer and something metres away: its share of the light that arrives.
float td_haze(float metres) {
    float humid = uWeatherActive > 0.5 ? td_saturate(uWeatherHere.w) : 0.6;
    return 1.0 - exp(-td_air_metres(metres) / mix(80000.0, 30000.0, humid));
}

// The same for something dh metres above the viewer: the line of sight to it climbs out of the
// haze, which thins with height (scale height 1.5 km), so a far storm's top stands out clear
// above its hazy foot.
float td_haze(float metres, float dh) {
    float humid = uWeatherActive > 0.5 ? td_saturate(uWeatherHere.w) : 0.6;
    float x = max(dh, 0.0) / 1500.0;
    float f = x > 1e-3 ? (1.0 - exp(-x)) / x : 1.0;     // the mean density along the slant
    return 1.0 - exp(-td_air_metres(metres) * f / mix(80000.0, 30000.0, humid));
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

// How much the flashes now light the land around the player (add to a pack's sky ambient light).
vec3 td_flash_ambient() {
    if (uWeatherActive < 0.5 || uLightningCount < 0.5) return vec3(0.0);
    return vec3(0.75, 0.8, 1.0) * 1.5 * uLightningAmbient;
}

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
    if (abs(dir.y) > 1e-5) {
        float a = (lo_y - origin.y) / dir.y, b = (base_y - origin.y) / dir.y;
        t0 = max(t0, min(a, b));
        t1 = min(t1, max(a, b));
    } else if (origin.y > base_y || origin.y < lo_y) {
        return c;
    }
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

// One stretch of the middle layer along the ray, t0 to t1, in steps; virga: the fall streaks
// under it (thin ice, lit without a light march).
void td_mid_seg(inout TdClouds r, inout float weight, inout float weighted, vec3 origin, vec3 dir,
                float t0, float t1, TdLight L, float dither, int steps, float detail, bool virga) {
    float mpb = td_mpb();
    float dt = (t1 - t0) / float(steps);
    // (the cirrus' shade on the layer changes over kilometres: reckoned again every 1.5 km along the ray)
    vec2 up = vec2(1.0, 0.0);
    float up_at = -1e9;
    for (int i = 0; i < 32; i++) {
        if (i >= steps || r.transmittance < 0.01) break;
        float t = t0 + (float(i) + dither) * dt;
        vec3 p = origin + dir * t;
        p.y += td_curve(t * length(dir.xz));
        vec4 w = td_sample(p.xz), l = td_layers(p.xz);
        if (l.g + (virga ? 0.0 : l.a) < (virga ? 0.05 : 0.01)) continue;
        float metres = t * mpb;
        td_lod = clamp(log2(metres / 9000.0), 0.0, 3.0);
        vec2 q = (p.xz - uCloudDriftMidXZ) * mpb;
        float hm = td_alt(p.y);
        float saved_view = td_view_m;
        td_view_m = metres;
        float d = td_mid_cloud(q, p.xz * mpb, hm, w, l, metres < 30000.0 ? detail : 0.0);
        // (the light sees the elements at a few times the pixel)
        td_view_m = 4.0 * metres;
        if (d < 1e-3) { td_view_m = saved_view; continue; }
        float k = td_mid_k, ice = td_mid_ice, lit = td_mid_lit, sheet_k = td_mid_sheet;
        float sigma = d * k;
        float step_t = exp(-sigma * dt * mpb);
        // light: two samples up towards the light, within the layer
        float od = 0.0;
        if (!virga && sheet_k > 0.9) {
            // (an altostratus' sheet is even over the few hundred metres the light crosses: its depth
            // towards the light is the sample's own density up to the sheet's top, no samples needed;
            // the two light samples through it were most of its cost)
            float zs = hm - td_mid_base_m();
            // (the whole slant path to the top, up to 6 km: cut at 600 m, a sheet under a low sun was
            // lit as by a sun some times less dimmed than it is, and glowed round it; clouds-v4)
            od = sigma * min(max(0.85 * TD_MID_THICK - zs, 0.0) / max(L.dir.y, 0.1), 6000.0);
        } else if (!virga) {
            td_mid_coarse = true;
            float seg = 150.0;
            for (int j = 0; j < 2; j++) {
                vec3 ps = p + L.dir * ((float(j) + 0.5) * seg / mpb);
                vec2 qs = (ps.xz - uCloudDriftMidXZ) * mpb;
                od += td_mid_cloud(qs, ps.xz * mpb, td_alt(ps.y), w, l, 0.0) * td_mid_k * seg;
                seg *= 3.0;
            }
            td_mid_coarse = false;
        }
        td_view_m = saved_view;
        vec3 sun = td_sun_at_height ? td_sun_mid : L.color * (L.tint ? td_sun_tint(L.dir.y, hm) : vec3(1.0));
        // (elements side by side shade each other the more, the more of the sky they fill)
        sun *= mix(1.0, td_grazing(L.dir.y), (1.0 - sheet_k) * td_saturate(l.g * 1.2));
        float above = 1.0 - 0.4 * td_saturate((hm - td_mid_base_m()) / TD_MID_THICK);
        // (the cirrus above shades it: less straight sunlight, some of it passed on scattered)
        if (abs(t - up_at) * mpb > 1500.0) { up = td_upper_shade(p, L.dir, false); up_at = t; }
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
        float flux = mix(1.0, min(1.1 * td_mu0(L.dir.y), 1.0), sheet_k);
        float ms = single + (td_cloud_light(od, od, L.cos_view, 1.0) - single) * mix(1.0, thin, step(L.cos_view, 0.0)) * flux;
        vec3 sc = vec3(ms) + (td_ice_phase(L.cos_view, 0.05) - td_mie_phase(L.cos_view)) * (exp(-od) * ice);
        vec3 s = sun * (max(sc, 0.0) * lit * up.x + up.y * TD_ISO * 0.7) * L.day
               + L.sky * TD_ISO * (0.55 + 0.45 * (1.0 - above)) * mix(0.75, 1.0, lit);
        s += td_flash_light(p, d) * TD_ISO;
        s *= 0.96;
        s = mix(s, L.haze * TD_ISO, td_haze(metres, hm - td_alt(origin.y)));
        td_add(r, weight, weighted, s * (1.0 - step_t), step_t, t);
    }
}

// The middle layer between t0 and t1 along the ray (its fall streaks under it included), marched in
// its own steps: the layer itself in `steps`, the streaks in a third as many.
void td_march_mid(inout TdClouds r, inout float weight, inout float weighted, vec3 origin, vec3 dir,
                  float t0, float t1, TdLight L, float dither, int steps, float detail) {
    // where the ray crosses the layer's base
    float tb = abs(dir.y) > 1e-5 ? (td_y(td_mid_base_m()) - origin.y) / dir.y : (td_alt(origin.y) < td_mid_base_m() ? t1 : t0);
    tb = clamp(tb, t0, t1);
    int vs = max(3, steps / 3);
    if (dir.y >= 0.0 && td_alt(origin.y) < td_mid_base_m()) {
        if (tb > t0) td_mid_seg(r, weight, weighted, origin, dir, t0, tb, L, dither, vs, detail, true);
        if (t1 > tb) td_mid_seg(r, weight, weighted, origin, dir, tb, t1, L, dither, steps, detail, false);
    } else {
        if (tb > t0) td_mid_seg(r, weight, weighted, origin, dir, t0, tb, L, dither, steps, detail, false);
        if (t1 > tb) td_mid_seg(r, weight, weighted, origin, dir, tb, t1, L, dither, vs, detail, true);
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
    td_high_px = 0.0019 * t * mpb / max(abs(dir.y), 0.05);
    vec2 hc = td_high_cloud((p.xz - uCloudDriftHighXZ) * mpb, l);
    td_high_px = 0.0;
    if (hc.x < 1e-3) return;
    // seen at a slant, more of it lies along the ray (a slab, so not without bound)
    float tau = hc.x / max(abs(dir.y), 0.08);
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
    vec3 phase = td_ice_phase(L.cos_view, hc.y) * exp(-0.15 * tau) + 0.25 * TD_ISO * (1.0 - exp(-tau));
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
    L.sky = sky_color;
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
    if (layers && abs(dir.y) > 1e-5) {
        float ma = (td_y(td_mid_base_m() - TD_MID_VIRGA) - origin.y) / dir.y, mb = (td_y(td_mid_base_m() + TD_MID_THICK) - origin.y) / dir.y;
        m0 = max(0.0, min(ma, mb));
        m1 = min(max(ma, mb), t_end);
        float hh = (td_y(td_high_m()) - origin.y) / dir.y;
        if (hh > 0.0 && hh < t_end) th = hh;
    }
    bool mid_done = !(m1 > m0), high_done = th > 1e8;
    // (clouds set beyond 150 km: more steps, so the longer ray is not crossed in coarser ones)
    if (layers) steps = int(float(steps) * clamp(sqrt(uCloudOptions.y * mpb / 150000.0), 1.0, 1.42));
    int mid_steps = max(4, steps / 6);

    float weight = 0.0, weighted = 0.0;
    float base_m = td_base_m();
    // (the last fine sample's distance inside a heaped cloud's surface, where it was, and how far
    // along the ray the cloud has been taken in)
    float prev_sd = -1e4, prev_t = -1.0, done_t = 0.0;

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
    float lit_od = -1.0, lit_occ = 0.0;     // the light of the last lit sample
    float occ_at = -1e9;                    // (and where its skylight occlusion was reckoned)
    float up_at = -1e9;                     // (and where the higher layers' shade on it was)
    vec2 up = vec2(1.0, 0.0);
    // (once little of what lies behind still shows, the rest of the cloud along the ray is taken
    // to send what the last sample sent: the deep inside costs no more light marches)
    vec3 last_s = vec3(0.0);
    bool lit_any = false;
    float eye_m = td_alt(origin.y);
    int max_iter = min(steps * 3, 400);
    {
        float c0 = 2.0 * sqrt(span_t * max(fine_min, 1e-3)) / float(steps);
        t += dither * max(c0, fine_min);
    }
    for (int i = 0; i < 400; i++) {
        if (i >= max_iter || t >= t1 || r.transmittance < 0.035) break;
        float coarse = max(2.0 * sqrt(span_t * max(t - t0, fine_min)) / float(steps), fine_min);
        float fine_dt = min(coarse, max(t * 0.0075, 1.6 * fine_min));
        float ta = t;
        // the middle and high layers, in their turn along the ray
        if (!mid_done && ta >= m0 && m0 <= th) {
            td_march_mid(r, weight, weighted, origin, dir, m0, m1, L, dither, mid_steps, detail);
            mid_done = true;
        }
        if (!high_done && ta >= th) {
            td_add_high(r, weight, weighted, origin, dir, th, L);
            high_done = true;
        }
        if (!mid_done && ta >= m0) {
            td_march_mid(r, weight, weighted, origin, dir, m0, m1, L, dither, mid_steps, detail);
            mid_done = true;
        }

        vec3 p = origin + dir * ta;
        p.y += td_curve(ta * horizontal);
        float metres = ta * mpb;
        td_lod = clamp(log2(metres / 7000.0), 0.0, 3.0);
        td_view_m = metres;
        td_ray_m = metres;
        vec4 w, l;
        float near_detail = detail * (1.0 - smoothstep(25000.0, 70000.0, metres));
        td_far_detail = detail;     // (the coarse billows of big far clouds; not for the light)
        vec2 d = td_density_cell(p, deep_only, near_detail, w, l);
        td_far_detail = 0.0;
        float ins = td_inscatter;
        float skyv = td_sky_vis;
        vec2 base_l = td_base;
        float shell = td_cloud_x;
        // (the heap the sample lies in, its radius (metres); -1 in a layer or out of any heap)
        float heap_r = td_cloud_sd < 1e3 && td_cloud_x > -0.999 ? td_cloud_r : -1.0;
        if (!fine && d.x > 1e-3) {
            // cloud ahead: back up to the clear sample before and go on in fine steps
            fine = true;
            entered = false;
            empty = 0;
            hit_t = t;
            t = max(t0, t - max(coarse, last_dt) + dither * fine_dt);
            prev_t = -1.0;
            continue;
        }
        if (!fine && td_cloud_r > 0.05 * metres && shell * td_cloud_r > -0.3 * coarse * mpb) {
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
        float celsius = td_celsius(w);
        float sigma = td_extinction(d, celsius);          // per block
        // the step on: through a heaped cloud's surface (its lobes and fringe) a few pixels
        // long, so that each ray finds it where it is (no salt on the edges); inside dense
        // cloud as long as about one optical depth (little behind it shows anyway)
        float dt = coarse;
        if (fine) {
            dt = fine_dt;
            if (entered && shell > -0.23 && shell < 0.38 && d.x < 0.6) dt = min(dt, max(ta * 0.0045, fine_min));
            else if (d.x >= 0.6) dt = max(dt, min(1.1 / max(sigma, 1e-6), 2.0 * dt));
        } else if (d.x + d.y < 1e-3 && w.g < 0.42 && td_alt(p.y) > td_alt(td_cloud_top(w)) + 400.0 && abs(dir.y) > 0.02) {
            // (high over the tops here, with no storm near: no low cloud and no anvil can be this
            // high, so the steps lengthen: up to where the tops are, coming down, or twice as long
            // going up, where taller cloud further on is still found in time)
            if (td_anvils(p.xz).r < 0.01)
                dt = dir.y < 0.0 ? clamp(0.85 * (td_alt(p.y) - td_alt(td_cloud_top(w)) - 300.0) / (mpb * -dir.y), coarse, 4.0 * coarse) : 2.0 * coarse;
        }
        // how much of the ray the sample stands for: its step on, but where it is the first inside
        // a heaped cloud's surface, from where the ray crossed it (between it and the sample
        // before, from their distances to it), and where it is heading out, only as far as it
        // will cross it again: so each ray takes in the cloud from where its surface really is,
        // not from where its dithered samples happened to land (no salt on the edges)
        // (and the light is reckoned from just inside the surface, half a mean free path in, not
        // from wherever the first sample landed: lit surfaces without grain)
        float len = dt, t_light = ta;
        float sd = td_cloud_sd;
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
        prev_sd = sd;
        prev_t = fine ? ta : -1.0;
        t += dt;
        last_dt = dt;
        if (d.x + d.y < 1e-3) continue;
        float step_t = exp(-sigma * len);
        float hm = td_alt(p.y);
        vec3 pc = p + dir * (t_light - ta);     // (where the light is reckoned from)

        // light from the sun through the cloud above, in growing steps (metres: 30, 66, 145, ...);
        // far away, where a pixel spans more than the first steps, they merge into fewer, longer
        // ones reaching about as far (each doubling of the distance from 6 km on drops one)
        float od = 0.0, seg = 30.0, along = 0.0;
        float saved_lod = td_lod;
        td_lod = max(td_lod, 1.0);
        // (and one more where little of what lies behind still shows through)
        int merge = min(int(clamp(log2(metres / 6000.0) + 1.0, 0.0, 3.0)) + (r.transmittance < 0.3 ? 1 : 0),
                        max(light_steps - 2, 0));
        seg *= pow(2.2, float(merge));
        int detail_steps = (light_steps >= 6 ? 3 : (light_steps >= 4 ? 2 : 1)) - merge;
        // (a storm's trunk: its light sees its lobes' mean; seen sharp, each of its many lobes shaded
        // its neighbours in a speckle, grain all over the wall)
        if (abs(td_cloud_r - 1601.0) < 0.5) detail_steps = 0;
        // (above the cloud tops here, with no anvil overhead, the light meets no more cloud)
        float lid = w.g < 0.42 && td_anvils(p.xz).r < 0.01 ? td_cloud_top(w) + 250.0 / mpb : 1e9;
        // (a faint wisp in front of what was lit just before is lit as that was)
        bool faint = step_t > 0.97 && lit_od >= 0.0;
        // (the light sees the billows at a few times the view's pixel: their finest octaves only shimmer)
        // (near by, three times the pixel: the lobes shade each other crisply; further off, where
        // they are a few pixels across, six times)
        float lblur = mix(3.0, 6.0, smoothstep(16000.0, 30000.0, metres));
        td_view_m = lblur * metres + 300.0;
        td_light_march = true;
        for (int j = 0; j < 8; j++) {
            if (j >= light_steps - merge || faint) break;
            // the first steps (a few hundred metres) see the billows, so the lobes shade each
            // other and the creases between them; the rest the coarse shapes
            float ld = j < detail_steps ? near_detail : 0.0;
            vec3 pl = pc + L.dir * ((along + 0.5 * seg) / mpb);
            // (a long step stands for all the cloud along it: the shapes it sees are blurred to
            // about its length, so where it lands by a few metres more or less, or a cloud's edge
            // falls in it, changes little; sharp, they made the light flicker from pixel to pixel
            // into grain on every sunlit face; the light sees the shapes about twice as coarse as
            // the coarsest billows a pixel shows, so it lands on smooth shapes, not on lobes)
            td_view_m = max(lblur * metres + 300.0, 60.0 * lblur * seg);
            if (pl.y > lid) break;
            vec2 dl = td_density(pl, deep_only, ld);
            od += td_extinction(dl, celsius) / mpb * seg;
            along += seg;
            seg *= 2.2;
        }
        td_light_march = false;
        td_view_m = metres;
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

        // skylight: dimmed by the cloud overhead (storm bases and their rain are dark), and by the
        // cloud around the sample (its own shaded side sees half the sky, its inside less); the
        // ground lights the base a little (more over snow)
        float above = max(td_cloud_top(w) - p.y, 0.0) * mpb * w.r;
        float sky_t = 0.15 + 0.85 * exp(-above * 0.0004);
        // (under a deck, the sky's light comes down through it as the sun's does: diffused, the
        // two-stream transmission of the cloud above, not the 15 % or more of the open sky's that
        // heaped cloud gets from the sky round it)
        float deck = smoothstep(0.6, 0.95, w.r);
        float t_deck = 1.0 / (1.0 + 0.1125 * above * TD_CLOUD_EXTINCTION);
        sun *= mix(1.0, td_grazing(L.dir.y), deck);
        sky_t = mix(sky_t, min(sky_t, 0.1 + t_deck), deck);
        float occ = 0.0;
        if (faint || (light_steps >= 3 && abs(ta - occ_at) * mpb < max(60.0, 0.012 * metres))) {
            // (and within some tens of metres of where it was last reckoned, the same: it samples
            // hundreds of metres around)
            occ = lit_occ;
        } else if (light_steps >= 3) {
            occ_at = ta;
            td_lod = max(saved_lod, 1.0);
            // in a cone around the zenith (straight up, the
            // occlusion would draw every bump of the cloud out into a vertical streak)
            // (the same for every pixel, turning step by step along the ray: turned by the pixel's
            // dither, it left the shaded flanks, lit mostly by the sky, a static of grain)
            float ang = float(i) * 2.39996;
            vec2 o = vec2(cos(ang), sin(ang)) * 0.6 / mpb;
            // (far away the nearest sample merges into the next; none above the tops)
            float o1 = metres < 12000.0 && r.transmittance > 0.3 && p.y + 180.0 / mpb < lid ? td_density(pc + vec3(o.x * 180.0, 180.0 / mpb, o.y * 180.0), deep_only, 0.0).x : -1.0;
            float o2 = p.y + 600.0 / mpb < lid ? td_density(p + vec3(-o.y * 600.0, 600.0 / mpb, o.x * 600.0), deep_only, 0.0).x : 0.0;
            occ = (o1 < 0.0 ? o2 * 600.0 : o1 * 180.0 + o2 * 420.0)
                + (p.y + 1600.0 / mpb < lid ? td_density(p + vec3(-o.x * 1600.0, 1600.0 / mpb, -o.y * 1600.0), deep_only, 0.0).x * 1000.0 : 0.0);
            td_lod = saved_lod;
            occ *= TD_CLOUD_EXTINCTION;
        } else {
            occ = d.x * 8.0 * (1.0 - td_saturate((hm - base_m) / 1500.0));
        }
        lit_occ = occ;
        // (the sky's light through the cloud above: its two-stream diffuse transmission; a base sees
        // the sky only through the cloud, other points at least a third of it beside the cloud)
        float t_up = 1.0 / (1.0 + 0.1125 * occ);
        sky_t *= mix(mix(0.35, 1.0, t_up), t_up, base_l.y) * mix(0.55, 1.0, ins) * skyv;
        float snow = 1.0 - td_lstep(-2.0, 1.0, celsius);
        // (the ground's light: a Lambertian ground of albedo 0.12 (0.5 under snow) lit by the sun, mu0
        // rho E / pi in radiance, which a cloud's base, seeing the whole ground, reflects as a thick
        // cloud does (R about 1); its sides, low down, see half of it)
        vec3 ground = L.color * (L.tint ? td_sun_tint(L.dir.y, 0.0) : vec3(1.0)) * max(L.dir.y, 0.0)
                    * mix(0.12, 0.5, snow) * 0.3183 * mix(0.5, 1.0, base_l.y) * max(1.0 - td_saturate((hm - base_m) / 2000.0), base_l.y);
        float rain_share = d.y / max(d.x + d.y, 1e-4);
        float albedo = mix(0.98, 0.55, rain_share);
        // the middle and high layers above shade it (a deck of altostratus over heaps of cumulus
        // leaves them grey); they change over kilometres, so reckoned again only every few hundred
        // metres along the ray
        if (abs(ta - up_at) * mpb > max(300.0, 0.02 * metres)) {
            up = td_upper_shade(p, L.dir, true);
            up_at = ta;
        }
        // under a deck the sunlight comes down through it diffused: the two-stream transmission of the
        // cloud above (asymmetry 0.85: 1 / (1 + 0.75 tau (1 - g))), white, from all over the sky; the
        // light march reaches only a few kilometres and finds none of it under a deep deck, whose
        // underside it left black-blue. (The diffuse transmission's radiance, T mu0 E / pi, times
        // Kokhanovsky's K(mu) K(mu0), about 1.3 at these angles)
        if (deck > 0.0) sun_s = max(sun_s, deck * max(L.dir.y, 0.0) * 0.41 * t_deck * ins);
        vec3 s = sun * (sun_s * up.x + up.y * sky_t * TD_ISO) + L.sky * (sky_t * TD_ISO) + ground * (L.day * (up.x + up.y) * base_l.x);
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
    if (lit_any && r.transmittance < 0.035) {
        r.scattering += r.transmittance * last_s;
        r.transmittance = 0.0;
    }
    // layers the main march did not reach (it ended, or saw them first behind everything)
    if (!mid_done && !high_done && th < m0) {
        td_add_high(r, weight, weighted, origin, dir, th, L);
        high_done = true;
    }
    if (!mid_done && r.transmittance > 0.01) td_march_mid(r, weight, weighted, origin, dir, m0, m1, L, dither, mid_steps, detail);
    if (!high_done && r.transmittance > 0.01) td_add_high(r, weight, weighted, origin, dir, th, L);
    if (weight > 0.0) r.depth = weighted / weight;
    td_ray_m = 0.0;
    // rain curtains far off, in front of or behind the clouds along the ray
#if !defined TD_NO_CURTAINS
    {
        float reach = layers ? td_far_reach() : td_cloud_reach();
        TdCurtain rc = td_rain_curtains(origin, dir, max_distance, reach, light_dir, light_color, sky_color, haze_color,
                                        L.day, dither);
        if (rc.transmittance < 0.999) {
            if (weight <= 0.0 || rc.depth < r.depth) {
                r.scattering = rc.scattering + rc.transmittance * r.scattering;
                if (weight <= 0.0) r.depth = rc.depth;
            } else {
                r.scattering += r.transmittance * rc.scattering;
            }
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
        vec2 wd = td_wind_dir(), wp = vec2(-wd.y, wd.x), r = (p.xz - uAirDriftXZ) * mpb;
        float al = dot(r, wd), ac = dot(r, wp);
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
