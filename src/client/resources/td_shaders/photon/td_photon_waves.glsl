/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Wind waves on the sea and on lakes, from the regional weather's sea state.

    The surface is a random field with a continuous spectrum, as the sea is: no wave train, no pattern in it comes back.
    The mod transforms some thousand waves of random phase for each of ten bands of wavelengths (2 cm to 870 m) into a
    small moving picture of the band (SeaTiles: height, height a quarter of a period later, slopes; every wave at the
    speed the dispersion of gravity-capillary waves gives it, w^2 = g k + (sigma/rho) k^3, in real seconds). Here each
    band is laid over the sea in triangles whose corners show its picture from random places, turned and stretched a
    little and maybe upside down (Heitz and Neyret 2018: with weights whose squares add up to one the field stays
    Gaussian and keeps its variance); a hash of the corner's whole-number address decides, so it is as sharp and as new
    thousands of kilometres out. The triangles run with the band's group velocity, the waves through them, as wave groups
    do. Wave time is the client's own clock (real seconds, stopped while paused), not the server's game time.
    How high each wave is comes from the sea state where it is (uSeaStateTex, one texel per 64 blocks at
    scale 8, remembered by the mod from page to page and blended between pages):
      - the wind sea: Hs and Tp grown by the wind over its fetch and duration (SPM 1984), a JONSWAP spectrum with
        Goda's normalisation, shared among the bands by its integral (so Hs is exact), and Mitsuyasu's directional
        spreading around the wind;
      - swell: what is left of earlier wind seas after the wind dropped or turned;
      - any water in wind (a river, a pond, a cove) has at least the sea of a 200 m fetch;
      - from some three times the peak's wavenumber down to the capillaries the waves are in balance with the wind now,
        gusts included, so ripples and cat's-paws follow the gusts within seconds: Elfouhaily and others' (1997) spectrum,
        fitted to Cox & Munk's (1954) slopes (SeaSpectrum.balance); none below 1-2 m/s (glassy water, Kahma & Donelan 1988).
    Over shallow water the waves shoal (energy flux kept, Fenton & McKee's dispersion) and are limited by
    breaking (Hs <= 0.55 h); breaking waves leave surf foam (Baldock et al. 1998). Whitecaps cover the share
    of the sea Monahan & O'Muircheartaigh (1980) measured (less of a young sea: Zhao & Toba 2001), on the
    crests of the highest groups of every band and behind them; from 7 m/s on some of the foam lies in lines along the wind.
    How high a wave is never depends on who looks from where. Waves a pixel cannot show are filtered out (smaller copies
    of the pictures: no shimmer far off, no moire), by its size across the view for those that run across it and by its much
    greater length along the view for the others. Their slopes go on in what the pixel shows: they roughen the surface, which gives
    the sun's glitter its width (Cox & Munk), and turn the mean of what is seen towards the viewer, who sees the slopes
    that face him and not those behind them: so the far sea mirrors the sky well above the horizon, and is darker than it.
    Without the regional weather, outside the overworld, on flowing water or with the setting off, Photon's
    own waves are drawn.

    The water depth is the cell's mean depth over its water (sent by the server), and the pixel's own depth
    to the bed behind it where that is not far shallower (depthtex1 also holds swimmers, mobs and kelp).
    Known limits: wavelengths do not shorten and waves do not turn (refract) over shallow water (depth acts on
    their height only); swell from distant storms is not modelled; heave of the water surface is limited to
    0.11 blocks up (so the water's edge stays below the shore block's top) and 0.4 down; the pixels find the
    waves' true height along the view (td_wave_relief), but no crest can stand above the flat surface's horizon; within a band the spectrum has the shape it has at the player, only its height and its
    direction are those of the place.
*/
#if !defined TD_PHOTON_WAVES_INCLUDED
#define TD_PHOTON_WAVES_INCLUDED

uniform sampler2D uSeaTileTex;   // the bands' pictures: (height, a quarter period later, slopes along its sides) / (6 standard deviations)
uniform sampler2D uSeaStateTex;  // its last 10 rows, one a band: how the band's picture lies (SeaTiles.put); above them the AIR page's cells, 3 blocks high: (Hs, Tp, U10x, U10z), (Hs swell, Tp swell, wind sea dir), (swell dir, water kind, depth m)
uniform vec4 uSeaStateBox;       // its NW corner (xy, blocks) and size (zw, blocks); 0 = none
uniform vec4 uWaveSets;          // x bands drawn, y how much coarser they are read (steps of 2), w 1 = on
uniform vec4 uWaveCtl;           // x foam 0/1, y gust contrast 0..1, z heave 0/1, w unused
uniform vec4 uWaveAnchor;        // integer block position A the phases are relative to: A = zw * 4096 + xy
uniform vec4 uWaveNoise;         // foam lace lattice offsets (2.5 m: xy, 0.8 m: zw) modulo 65536 cells
uniform vec4 uWaveNoise2;        // cat's-paw lattice offset (220 m: xy) modulo 65536 cells
#if !defined TD_CAMERA_INT_DECLARED
#define TD_CAMERA_INT_DECLARED
uniform ivec3 cameraPositionInt; // the camera, unshifted (Iris shifts cameraPosition far from the origin)
uniform vec3 cameraPositionFract;
#endif

const float TD_WG = 9.81;
const int TD_BANDS = 10;
const float TD_CAP_LIFE = 0.24;  // share of a breaking wave's length under its foam (the mean of its cover over the wave)
const int TD_CAP_BANDS = 7;      // the bands whose waves break white: 1.3 m and longer
const int TD_TAPS = 4;           // readings of a picture along a pixel that is longer than wide

// --- per pixel context, set by the patched call sites ---------------------------------------------------
vec3 td_wave_scene = vec3(0.0);                                       // surface position (scene, blocks)
mat3 td_wave_tbn = mat3(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0); // the caller's tangent frame
float td_wave_footprint = -1.0;                                       // pixel size on the surface (blocks)
float td_wave_depth = -1.0;                                           // water depth (blocks), < 0 unknown
bool td_wave_has_context = false;
vec2 td_wave_offset = vec2(0.0);                                      // parallax shift (world xz, blocks)
// results for the material
float td_wave_foam = 0.0;
float td_wave_roughness = -1.0;                                       // < 0: waves not drawn by the weather

void td_wave_context(vec3 scene_pos, mat3 tbn, float footprint, float depth_blocks) {
    td_wave_scene = scene_pos;
    td_wave_tbn = tbn;
    td_wave_footprint = footprint;
    td_wave_depth = depth_blocks;
    td_wave_has_context = true;
    td_wave_offset = vec2(0.0);
    td_wave_foam = 0.0;
    td_wave_roughness = -1.0;
}

bool td_waves_on() {
#if defined WORLD_OVERWORLD
    return uWeatherActive > 0.5 && uWaveSets.w > 0.5;
#else
    return false;
#endif
}

// Position relative to the phase anchor (exact integer part), and in world blocks.
vec2 td_wave_p(vec2 scene_xz) {
    ivec2 a = ivec2(uWaveAnchor.zw) * 4096 + ivec2(uWaveAnchor.xy);
    return vec2(cameraPositionInt.xz - a) + (cameraPositionFract.xz + scene_xz);
}
vec2 td_wave_world(vec2 scene_xz) {
    return vec2(cameraPositionInt.xz - ivec2(uWorldOrigin.xz)) + (cameraPositionFract.xz + scene_xz);   // (as td_world_pos)
}

// --- hashing, noise ---------------------------------------------------------------------------------------
float td_wave_hash(ivec2 p, uint salt) {
    uint h = uint(p.x) * 0x8da6b343u ^ uint(p.y) * 0xd8163841u ^ salt * 0xcb1ab31fu;
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    h ^= h >> 15u;
    return float(h & 0xffffffu) * (1.0 / 16777215.0);
}

// Value noise on a lattice of period 65536 cells, 0..1: fed anchor-relative coordinates plus an offset the mod
// computes in double precision (uWaveNoise), so it is as sharp at 400 km as at the origin.
float td_wave_vnoise_p(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    ivec2 c = ivec2(i) & ivec2(65535), c1 = (c + ivec2(1)) & ivec2(65535);
    f = f * f * (3.0 - 2.0 * f);
    float a = td_wave_hash(c, salt), b = td_wave_hash(ivec2(c1.x, c.y), salt);
    float d = td_wave_hash(ivec2(c.x, c1.y), salt), e = td_wave_hash(c1, salt);
    return mix(mix(a, b, f.x), mix(d, e, f.x), f.y);
}

// Value noise on an integer lattice (no period), 0..1.
float td_wave_vnoise(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    ivec2 c = ivec2(i);
    f = f * f * (3.0 - 2.0 * f);
    float a = td_wave_hash(c, salt), b = td_wave_hash(c + ivec2(1, 0), salt);
    float d = td_wave_hash(c + ivec2(0, 1), salt), e = td_wave_hash(c + ivec2(1, 1), salt);
    return mix(mix(a, b, f.x), mix(d, e, f.x), f.y);
}

// --- sea state ---------------------------------------------------------------------------------------------
struct TdSea {
    float hs_ws, tp_ws;   // wind sea (m, s)
    float hs_sw, tp_sw;   // swell
    vec2 dir_ws, dir_sw;  // the way they go (unit, x east, y = z south)
    vec2 u10;             // wind at 10 m (m/s)
    float depth;          // the cell's mean water depth (m), 0 unknown
};

// CEM fetch-limited wind sea, capped at full development.
void td_wave_cem(float u, float fetch, out float hs, out float tp) {
    if (u < 0.5) { hs = 0.0; tp = 0.0; return; }
    float chi = TD_WG * fetch / (u * u);
    hs = min(0.2433, 0.0016 * sqrt(chi)) * u * u / TD_WG;
    tp = min(8.134, 0.2857 * pow(chi, 1.0 / 3.0)) * u / TD_WG;
}

TdSea td_wave_sea(vec2 world_xz, float surface_y) {
    TdSea s;
    // beyond the sea-state box: the regional wind (the player's without a grid), the fetch by where the water lies
    vec2 w = td_wind(world_xz);
    float u = length(w);
    vec2 dw = u > 0.01 ? w / u : vec2(1.0, 0.0);
    bool at_sea_level = abs(surface_y - uSeaLevelY) < 1.5;
    float hs, tp, hs_min, tp_min;
    td_wave_cem(u, at_sea_level ? 2e5 : 5e3, hs, tp);
    td_wave_cem(u, 200.0, hs_min, tp_min);
    s.hs_ws = hs; s.tp_ws = tp; s.hs_sw = 0.0; s.tp_sw = 0.0;
    s.dir_ws = dw; s.dir_sw = dw; s.u10 = w; s.depth = 0.0;
    if (uSeaStateBox.z > 0.0) {
        vec2 uv = (world_xz - uSeaStateBox.xy) / uSeaStateBox.zw;
        vec2 e = min(uv, 1.0 - uv);
        float inside = td_lstep(0.0, 0.125, min(e.x, e.y));
        if (inside > 0.0) {
            ivec2 size = textureSize(uSeaStateTex, 0);
            float block = float(size.y - TD_BANDS) / 3.0 / float(size.y);
            size.y = (size.y - TD_BANDS) / 3;
            vec2 h = 0.5 / vec2(size);
            vec2 q = clamp(uv, h, 1.0 - h);
            vec4 a = textureLod(uSeaStateTex, vec2(q.x, q.y * block), 0.0);
            vec4 b = textureLod(uSeaStateTex, vec2(q.x, (q.y + 1.0) * block), 0.0);
            vec4 c = textureLod(uSeaStateTex, vec2(q.x, (q.y + 2.0) * block), 0.0);
            // the kind of water of the cell itself (not filtered): above sea level, only a lake has the cell's
            // waves; a pond or a river reach there gets the sea of its own short fetch
            ivec2 cell = clamp(ivec2(floor(uv * vec2(size))), ivec2(0), size - 1);
            float kind = texelFetch(uSeaStateTex, ivec2(cell.x, cell.y + 2 * size.y), 0).z;
            bool pond = !at_sea_level && abs(kind - 0.5) > 0.2;
            float keep = pond ? 0.0 : 1.0;
            float hs_pond, tp_pond;
            td_wave_cem(length(a.zw), 200.0, hs_pond, tp_pond);
            s.hs_ws = mix(hs, pond ? hs_pond : a.x, inside);
            s.tp_ws = mix(tp, pond ? tp_pond : a.y, inside);
            s.u10 = mix(w, a.zw, inside);
            s.hs_sw = b.x * keep * inside;
            s.tp_sw = b.y;
            vec2 d1 = mix(dw, b.zw, inside), d2 = c.xy;
            s.dir_ws = dot(d1, d1) > 1e-6 ? normalize(d1) : dw;
            s.dir_sw = dot(d2, d2) > 1e-6 ? normalize(d2) : s.dir_ws;
            s.depth = c.w;
        }
    }
    // whatever the cell says (a river, a pond, a cove the 64-block cell does not see), water in wind has at least
    // the sea of a short fetch
    if (s.hs_ws < hs_min) {
        s.hs_ws = hs_min;
        s.tp_ws = tp_min;
    }
    return s;
}

// The sea where only a share of its waves' energy comes past the land; the wind raises that of a short fetch there itself.
TdSea td_wave_in_lee(TdSea s, float open) {
    if (open >= 1.0) return s;
    float hs, tp, a = sqrt(open);
    td_wave_cem(length(s.u10), 200.0, hs, tp);
    float ws = s.hs_ws * a;
    s.tp_ws = mix(min(tp, s.tp_ws), s.tp_ws, smoothstep(1.0, 2.0, ws / max(hs, 1e-3)));
    s.hs_ws = max(ws, min(hs, s.hs_ws));
    s.hs_sw *= a;
    return s;
}

// --- spectrum ----------------------------------------------------------------------------------------------
// Share of a JONSWAP sea's energy in waves of less than x times its peak's frequency (to within 0.015). eps: the share
// of the peak's enhancement, 1 - 1 / (1 + 0.225 (gamma - 1)).
float td_wave_below(float x, float eps) {
    float y = 1.0 / (x * x);
    return mix(exp(-1.25 * y * y), smoothstep(0.87, 1.15, x), eps);
}

// Shoaling coefficient of a wave of deep-water wavenumber k0 (rad/m) in depth h (m), Fenton & McKee's dispersion.
float td_wave_shoal(float k0, float h) {
    float k0h = k0 * h;
    if (h <= 0.0 || k0h > 3.0) return 1.0;
    float k = k0 / pow(tanh(pow(max(k0h, 1e-4), 0.75)), 2.0 / 3.0);
    float kh2 = 2.0 * k * h;
    float n = 0.5 * (1.0 + kh2 / sinh(max(kh2, 1e-4)));
    return min(sqrt(0.5 * k / (n * k0)), 2.0);
}

// Inverse of the normal CDF for p < 0.5 (Abramowitz & Stegun 26.2.23).
float td_wave_probit(float p) {
    float t = sqrt(-2.0 * log(clamp(p, 1e-6, 0.5)));
    return -(t - (2.515517 + 0.802853 * t + 0.010328 * t * t) / (1.0 + 1.432788 * t + 0.189269 * t * t + 0.001308 * t * t * t));
}

// --- the prepared sea at one pixel -------------------------------------------------------------------------
const int TD_LAST_HEAVED = 5;                    // the last band with waves of 5 m and more
const vec2 TD_TILE_CELL = vec2(129.0, 194.0);    // a band's place in uSeaTileTex, 5 beside each other
const vec2 TD_TILE_ATLAS = vec2(645.0, 388.0);

struct TdWaveState {
    TdSea sea;
    float wp_ws, wp_sw;                          // peaks (rad/s)
    float norm_ws, norm_sw;                      // shares of the wind sea and of the swell drawn (1; less on the surf's own mesh)
    float scale;                                 // shelter x depth-limited breaking
    float depth_m;                               // < 0 unknown
    float ustar, onset;                          // friction velocity with gusts, onset of wind waves
    float slopes;                                // mean square slope of all the waves here, however short
    vec2 wind_dir;
    vec3 turn;                                   // how the wind sea, the swell and the wind here differ from the player's (rad)
    float qb;                                    // fraction of breaking waves (surf)
    float hs_total;                              // Hs after shoaling and breaking (m)
    bool calm;                                   // no waves at all (glassy water): nothing to sum
    vec3 energy[TD_BANDS];                       // variance of the height (m^2): wind sea, swell, short waves in balance with the wind
    float caps[TD_BANDS];      // each band's share of the sea's whitecaps
};

struct TdBand {
    vec4 grid;     // blocks to the triangles' skewed cells (2 x 2)
    vec4 place;    // the anchor among them: fraction, cell mod 4096
    vec4 cell;     // cell / 4096; mean and root mean square wavenumber (rad/m)
    vec4 keep;     // what the smaller copies keep of the slopes; ln of the band's longest wave over its shortest
    vec4 span;     // frequencies from, to (rad/s), a texel (blocks), 1: has waves
};
vec4 td_wave_number(int i, int b) { return texelFetch(uSeaStateTex, ivec2(i, textureSize(uSeaStateTex, 0).y - TD_BANDS + b), 0); }
TdBand td_wave_band(int b) {
    return TdBand(td_wave_number(0, b), td_wave_number(1, b), td_wave_number(2, b), td_wave_number(3, b), td_wave_number(4, b));
}
int td_wave_bands() { return min(int(uWaveSets.x), TD_BANDS); }
float td_wave_omega(float k) { return sqrt(TD_WG * k + 7.4e-5 * k * k * k); }

// Which of a band's copies a pixel reads (0: the picture itself, 3: the smallest; from there on the band fades, at 4 it is gone).
float td_wave_lod(vec4 span, float footprint) {
    return max(log2(1.25 * max(footprint, 1e-4) / span.z) + uWaveSets.y, 0.0);
}
float td_wave_lod(TdBand k, float footprint) { return td_wave_lod(k.span, footprint); }
// Share of the band's slope variance left at that.
float td_wave_kept(TdBand k, float lod) {
    float f = lod - floor(lod), l = floor(lod);
    float a = l < 0.5 ? 1.0 : l < 1.5 ? k.keep.x : l < 2.5 ? k.keep.y : l < 3.5 ? k.keep.z : 0.0;
    float b = l < 0.5 ? k.keep.x : l < 1.5 ? k.keep.y : l < 2.5 ? k.keep.z : 0.0;
    return mix(a, b, f);
}
// Standard deviation of the band's height here (blocks). (A macro, as is td_wave_turned: a TdWaveState holds all bands, and
// handed to a function it is copied each time.)
float td_wave_sd_of(vec3 e, float norm_ws, float norm_sw, float mpb) {
    return sqrt(norm_ws * e.x + norm_sw * e.y + e.z) / mpb;
}
#define td_wave_sd(st, b, mpb) td_wave_sd_of((st).energy[b], (st).norm_ws, (st).norm_sw, mpb)

float td_wave_angle(float a) { return a - 6.2831853 * floor(a / 6.2831853 + 0.5); }

/*
    The short waves in balance with the wind: SeaSpectrum.balance, here with what is the same for all k worked out once.
    Curvature spectrum B(k) = k^3 S(k), slope variance per unit of ln k.
*/
struct TdShort { float kp, low, fall, high; };

TdShort td_wave_short(float u, float wp) {
    float age = clamp(u * wp / TD_WG, 0.84, 5.0), scale = u / (u + 1.2);
    TdShort w;
    w.kp = TD_WG * age * age / (u * u);
    float l = log(0.42 * u / log(10.0 / (3.7e-5 * u * u / TD_WG * pow(age, 0.9))) / 0.23);
    w.low = 3e-3 * sqrt(age) * sqrt(TD_WG / w.kp) * scale;
    w.fall = age / 3.16228;
    w.high = 0.115 * max(0.002, 0.01 * (1.0 + (l < 0.0 ? l : 3.0 * l))) * scale;
    return w;
}
float td_wave_balance(TdShort w, float k) {
    float z = k * (1.0 / 370.0) - 1.0;
    return (w.low * exp(-w.fall * (sqrt(k / w.kp) - 1.0)) + w.high * exp(-0.25 * z * z)) * k / td_wave_omega(k);
}
// How far it has taken over from the tail of the wind sea: from 3 to 10 times the peak's wavenumber.
float td_wave_balanced(TdShort w, float k) { return smoothstep(0.0, 1.0, log(k / (3.0 * w.kp)) * 0.830583); }

// What the bands of the sea at one pixel are worked out from.
struct TdSeaParts {
    TdShort wind;       // the short waves in balance with the wind
    vec2 var;           // variance of the two seas' height (m^2)
    vec2 wp;            // their peaks (rad/s)
    bool swell;         // whether there is any
    float u_eff, eps;   // the wind in its gusts (m/s); how peaked the spectrum is
    float onset;        // of the wind's waves
    float shelter;
};

// The sea at one pixel but for its bands.
TdWaveState td_wave_start(TdSea sea, vec2 scene_xz, float depth_blocks, float skylight, out TdSeaParts q) {
    TdWaveState st;
    st.sea = sea;
    float mpb = td_wave_mpb();
    // the water's depth: the pixel's own (to the bed behind it), but not much shallower than the cell's mean over its
    // water: depthtex1 also holds swimmers, fish, boats, kelp and seagrass, which are no shoal
    float cell = st.sea.depth * (mpb / td_mpb());   // the server's true metres, at the waves' scale
    float pix = depth_blocks >= 0.0 ? depth_blocks * mpb : -1.0;
    st.depth_m = pix >= 0.0 ? (cell > 0.0 ? max(pix, 0.5 * cell) : pix) : (cell > 0.0 ? cell : -1.0);

    float u = length(st.sea.u10);
    st.wind_dir = u > 0.01 ? st.sea.u10 / u : st.sea.dir_ws;
    st.wp_ws = st.sea.tp_ws > 0.05 ? 6.2831853 / st.sea.tp_ws : 100.0;
    st.wp_sw = st.sea.tp_sw > 0.05 ? 6.2831853 / st.sea.tp_sw : 100.0;

    // gusts: cat's-paws, patches of stronger wind (100-300 m) drifting with the air
    float gust = clamp(uWaveCtl.y, 0.0, 1.0);
    vec2 gq = td_wave_p(scene_xz) * (mpb / 220.0) + uWaveNoise2.xy;
    float cats_paw = 0.65 * td_wave_vnoise_p(gq, 11u) + 0.35 * td_wave_vnoise_p(gq * 2.0 + 17.0, 12u);
    q.u_eff = u * max(0.0, 1.0 + 1.6 * gust * (cats_paw - 0.5));
    float cd = q.u_eff < 11.0 ? 1.2e-3 : (0.49 + 0.065 * q.u_eff) * 1e-3;
    st.ustar = sqrt(cd) * q.u_eff;
    st.onset = smoothstep(1.0, 2.0, q.u_eff);

    st.norm_ws = 1.0; st.norm_sw = 1.0; st.slopes = 0.0; st.qb = 0.0; st.hs_total = 0.0;
    // Photon's shelter: little wind where little sky is seen (pools under roofs, caves)
    q.shelter = td_lstep(0.6, 1.0, skylight);
    st.scale = q.shelter;
    st.turn = vec3(0.0);
    st.calm = st.sea.hs_ws + st.sea.hs_sw < 1e-3 && st.onset * q.shelter <= 0.0;
    if (st.calm) return st;

    // the tiles lie as the sea at the player runs: how far it is turned here
    vec4 to = td_wave_number(5, 0);
    st.turn.x = td_wave_angle(atan(st.sea.dir_ws.y, st.sea.dir_ws.x) - to.x);
    st.turn.y = st.sea.hs_sw > 0.0 ? td_wave_angle(atan(st.sea.dir_sw.y, st.sea.dir_sw.x) - to.y) : 0.0;
    st.turn.z = td_wave_angle(atan(st.wind_dir.y, st.wind_dir.x) - to.z);

    float age = u / (TD_WG / st.wp_ws);
    q.eps = 1.0 - 1.0 / (1.0 + 0.225 * 2.3 * td_lstep(0.83, 3.0, age));   // (gamma 1 to 3.3)
    q.var = vec2(st.sea.hs_ws * st.sea.hs_ws, st.sea.hs_sw * st.sea.hs_sw) / 16.0;
    q.wind = td_wave_short(max(q.u_eff, 0.6), st.wp_ws);
    q.wp = vec2(st.wp_ws, st.wp_sw);
    q.swell = st.sea.hs_sw > 0.0;
    q.onset = st.onset;
    return st;
}

// (Not from the TdWaveState, which would be copied for every band: td_wave_sd.)
// How much of the two seas lies in waves longer than the band's shortest (0..1).
vec2 td_wave_longer(TdSeaParts q, vec4 span) {
    return vec2(td_wave_below(span.y / q.wp.x, q.eps), q.swell ? td_wave_below(span.y / q.wp.y, 0.474) : 0.0);
}

// Band b's part of the two seas (up to its shortest wave; below: up to its longest), and of the short waves in balance with
// the wind, which take over from their tails.
vec3 td_wave_energy(TdSeaParts q, TdBand k, int b, vec2 up, vec2 below) {
    vec2 e = q.var * max(up - below, 0.0);
    // (the integral of B k^-2 over ln k, by Gauss at two points)
    float mid = td_wave_number(5, b).w, apart = exp(0.288675 * k.keep.w), k1 = mid / apart, k3 = mid * apart;
    float t1 = td_wave_balanced(q.wind, k1), t3 = td_wave_balanced(q.wind, k3), eq = 0.0;
    if (t3 > 0.0) eq = 0.5 * k.keep.w * q.onset * (t1 * td_wave_balance(q.wind, k1) / (k1 * k1) + t3 * td_wave_balance(q.wind, k3) / (k3 * k3));
    e *= 1.0 - 0.5 * (t1 + t3);
    return vec3(e, eq);
}

// The sea at one pixel.
TdWaveState td_wave_prepare_sea(TdSea sea, vec2 scene_xz, float depth_blocks, float skylight) {
    TdSeaParts q;
    TdWaveState st = td_wave_start(sea, scene_xz, depth_blocks, skylight, q);
    if (st.calm) return st;
    bool shallow = st.depth_m >= 0.0;
    vec2 below = vec2(0.0);
    float shoaled = 0.0, drawn = 0.0;
    int n = td_wave_bands();
    float breaking = 0.0;
    for (int b = 0; b < TD_BANDS; b++) {
        st.energy[b] = vec3(0.0);
        st.caps[b] = 0.0;
        if (b >= n) continue;
        vec4 span = td_wave_number(4, b);
        vec2 up = td_wave_longer(q, span);
        if (span.w < 0.5) continue;              // (a band without waves: what little it has goes to the next)
        TdBand k = td_wave_band(b);
        vec3 e = td_wave_energy(q, k, b, up, below);
        below = up;
        drawn += (e.x + e.y + e.z) * k.cell.w * k.cell.w;
        float ks = shallow ? td_wave_shoal(k.cell.z, st.depth_m) : 1.0;
        shoaled += (e.x + e.y) * ks * ks;
        st.energy[b] = e * (ks * ks);
        // whitecaps: waves of all sizes break. Most of the work is done by those that run at about 0.6 of the longest ones'
        // speed, a third as long, and less by the longest and by much shorter ones (Gemmrich, Banner and Garrett 2008);
        // swell does not break here
        float ratio = log(k.cell.z * TD_WG / (st.wp_ws * st.wp_ws) / 3.0), driven = (e.x + e.z) / max(e.x + e.y + e.z, 1e-12);
        if (b < TD_CAP_BANDS) st.caps[b] = exp(-0.5 * ratio * ratio) * k.keep.w * driven * driven * td_lstep(0.8, 1.6, 6.2831853 / k.cell.z);
        breaking += st.caps[b];
    }
    // (the bands leave out the capillaries under 2 cm, and all short ones at a low quality)
    st.slopes = max(drawn, mix(1e-5, 0.003 + 5.12e-3 * q.u_eff, st.onset));
    float hs_shoaled = 4.0 * sqrt(shoaled);
    float brk = 1.0;
    if (shallow && hs_shoaled > 1e-3) {
        brk = min(1.0, 0.55 * st.depth_m / hs_shoaled);
        // Baldock et al. (1998): share of waves breaking, H_b = 0.78 h, H_rms = Hs / sqrt 2
        float ratio = 0.78 * st.depth_m * 1.41421 / hs_shoaled;
        st.qb = exp(-ratio * ratio);
    }
    st.hs_total = hs_shoaled * brk;
    st.scale = brk * q.shelter;
    for (int b = 0; b < TD_BANDS; b++) { st.energy[b] *= st.scale * st.scale; st.caps[b] /= max(breaking, 1e-6); }
    st.slopes *= st.scale * st.scale;
    st.onset *= q.shelter;
    return st;
}

// --- the surface -----------------------------------------------------------------------------------------
struct TdWaveSurface {
    vec3 normal;      // world space, up
    float height;     // blocks
    vec4 crest[TD_CAP_BANDS];   // the bands that break: height, a quarter of a wave later (both in standard deviations), how much
                                // the longer waves press them together here, a pixel's length in radians of the wave
    float mss, rest;  // mean square slope of the waves drawn, of those the pixel does not show
};

vec4 td_wave_texel(int b, vec2 at, float level) {
    vec2 o = level < 0.5 ? vec2(0.0) : vec2(level < 1.5 ? 0.0 : level < 2.5 ? 65.0 : 98.0, 129.0);
    o += vec2(float(b % 5), float(b / 5)) * TD_TILE_CELL;
    return textureLod(uSeaTileTex, (o + at * exp2(-level) + 0.5) / TD_TILE_ATLAS, 0.0);
}

uint td_wave_corner(ivec2 c, uint salt) {
    uint h = uint(c.x) * 0x9e3779b1u;
    h = ((h ^ (h >> 15u)) + uint(c.y)) * 0x85ebca77u;
    h = ((h ^ (h >> 13u)) + salt) * 0xc2b2ae3du;
    h = (h ^ (h >> 16u)) * 0x27d4eb2fu;
    return h ^ (h >> 15u);
}

// How far the band's waves are turned here (rad), by the parts of the seas in it.
#define td_wave_turned(st, b) td_wave_turned_of((st).turn, (st).energy[b])
float td_wave_turned_of(vec3 turn, vec3 e) {
    float a = dot(turn, e) / max(e.x + e.y + e.z, 1e-12);
    return sign(a) * max(abs(a) - 0.02, 0.0);
}

/*
    Where the three views of band b lie that meet at p (relative to the anchor): c: how their picture is turned (tiles per
    block), where p is in it; w: their weights, some upside down. Good for all readings close by: how the views fade into
    each other hardly changes over a few waves.
*/
struct TdPlace { vec4 c[3]; vec3 w; };
TdPlace td_wave_place(int b, TdBand k, vec2 p, float turn) {
    TdPlace o;
    vec2 g = k.place.xy + k.grid.xy * p.x + k.grid.zw * p.y;
    vec2 i = floor(g), f = g - i;
    ivec2 c = ivec2(k.cell.xy) * 4096 + ivec2(k.place.zw) + ivec2(i);
    bool upper = f.x + f.y >= 1.0;
    o.w = upper ? vec3(f.x + f.y - 1.0, 1.0 - f.x, 1.0 - f.y) : vec3(1.0 - f.x - f.y, f.y, f.x);
    o.w /= length(o.w);
    vec2 r = turn != 0.0 ? vec2(cos(turn), sin(turn)) : vec2(1.0, 0.0);
    for (int j = 0; j < 3; j++) {
        ivec2 at = j == 0 ? ivec2(upper ? 1 : 0) : j == 1 ? ivec2(0, 1) : ivec2(1, 0);
        uint h = td_wave_corner(c + at, uint(b));
        vec4 m = td_wave_number(6 + int(h & 15u), b);
        vec2 q = p;
        if (turn != 0.0) {
            // turned about the corner
            vec2 off = f - vec2(at);
            off = (vec2(k.grid.w, -k.grid.y) * off.x + vec2(-k.grid.z, k.grid.x) * off.y) / (k.grid.x * k.grid.w - k.grid.y * k.grid.z);
            q = p - off + vec2(r.x * off.x + r.y * off.y, -r.y * off.x + r.x * off.y);
        }
        o.c[j] = vec4(m.x * r.x + m.y * r.y, m.y * r.x - m.x * r.y,
            fract(vec2(m.x * q.x - m.y * q.y, m.y * q.x + m.x * q.y) + m.zw + vec2((h >> 5u) & 8191u, (h >> 18u) & 8191u) / 8192.0));
        if ((h & 16u) != 0u) o.w[j] = -o.w[j];
    }
    return o;
}

/*
    Band b at a distance dp from there: height, height a quarter of a period later, slopes along x and z, each in
    standard deviations.
*/
vec4 td_wave_read(int b, TdBand k, TdPlace o, vec2 dp, float lod) {
    float level = min(floor(lod), 3.0), next = lod < 3.0 ? clamp(1.6 * (lod - level) - 0.3, 0.0, 1.0) : 0.0;
    vec4 sum = vec4(0.0);
    for (int j = 0; j < 3; j++) {
        if (abs(o.w[j]) < 0.01) continue;
        vec4 c = o.c[j];
        vec2 uv = fract(c.zw + vec2(c.x * dp.x - c.y * dp.y, c.y * dp.x + c.x * dp.y)) * 128.0;
        vec4 t = next < 1.0 ? td_wave_texel(b, uv, level) : vec4(0.0);
        if (next > 0.0) t = mix(t, td_wave_texel(b, uv, level + 1.0), next);
        vec2 n = c.xy * (128.0 * k.span.z);
        t.zw = vec2(n.x * t.z + n.y * t.w, n.x * t.w - n.y * t.z);
        sum += o.w[j] * t;
    }
    return sum * (6.0 * clamp(4.0 - lod, 0.0, 1.0));
}
// The height alone, from the copy level (0, 1, 2, 3).
float td_wave_read_height(int b, TdPlace o, vec2 dp, float level) {
    float sum = 0.0;
    for (int j = 0; j < 3; j++) {
        vec4 c = o.c[j];
        sum += o.w[j] * td_wave_texel(b, fract(c.zw + vec2(c.x * dp.x - c.y * dp.y, c.y * dp.x + c.x * dp.y)) * 128.0, level).x;
    }
    return 6.0 * sum;
}
vec4 td_wave_sample(int b, TdBand k, vec2 p, float lod, float turn) {
    return td_wave_read(b, k, td_wave_place(b, k, p, turn), vec2(0.0), lod);
}

/*
    The waves at p (relative to the anchor) as a pixel shows them. footprint: its longer side on the water (blocks), which lies
    along the view; the shorter one is that times the sine of the angle at which it is seen.
*/
TdWaveSurface td_wave_surface(TdWaveState st, vec2 p, float footprint) {
    TdWaveSurface s;
    s.normal = vec3(0.0, 1.0, 0.0);
    s.height = 0.0; s.mss = 0.0; s.rest = 0.0;
    for (int b = 0; b < TD_CAP_BANDS; b++) s.crest[b] = vec4(0.0, 0.0, 0.0, 99.0);
    if (st.calm) return s;
    float mpb = td_wave_mpb();
    vec3 v = normalize(td_wave_scene);
    float f = max(footprint, 1e-4), across = f * clamp(abs(v.y), 1.0 / 64.0, 1.0);
    vec2 away = v.xz / max(length(v.xz), 1e-3), grad = vec2(0.0), carried = vec2(0.0);
    float h = 0.0, pinch = 0.0, pinch_var = 0.0;
    int n = td_wave_bands();
    for (int b = 0; b < n; b++) {
        float sd = td_wave_sd(st, b, mpb);
        if (sd <= 0.0) continue;
        TdBand k = td_wave_band(b);
        // readings along the pixel, each as long as the picture's texels or the pixel's width allow
        int taps = clamp(int(ceil(f / max(across, 1.6 * k.span.z))), 1, TD_TAPS);
        float each = f / float(taps), lod = td_wave_lod(k, taps > 1 ? max(across, each) : f);
        if (lod >= 4.0) break;
        // the short waves ride on the longer ones, whose orbits carry them to and fro: closer together on the crests,
        // wider apart in the troughs
        vec2 q = b > TD_LAST_HEAVED ? p - carried : p;
        float turn = td_wave_turned(st, b), k1 = k.cell.z * mpb, steep = sd * k.cell.w * mpb, kept = td_wave_kept(k, lod);
        TdPlace here = td_wave_place(b, k, q, turn);
        vec4 w = vec4(0.0);
        for (int j = 0; j < taps; j++) w += td_wave_read(b, k, here, away * (each * (float(j) + 0.5 - 0.5 * float(taps))), lod);
        w /= float(taps);
        if (taps > 1) {
            // (the mean, over all directions, of what a stretch of that length leaves of a wave)
            float x = 0.5 * k.cell.w * mpb * f;
            kept *= pow(1.0 + x * x * x, -0.33333);
        }
        h += sd * w.x;
        grad += steep * w.zw;
        if (b <= TD_LAST_HEAVED) carried += steep / k1 * w.zw;
        if (b < TD_CAP_BANDS) s.crest[b] = vec4(w.xy / sqrt(max(kept, 0.1)), pinch, k1 * f);
        pinch += k1 * sd * w.x;
        pinch_var += k1 * k1 * sd * sd * kept;
        s.mss += steep * steep * kept;
    }
    // trochoids: crests sharpen (the exact Lagrangian wave), held back where they would loop over
    float q = min(1.0, 0.2 / sqrt(max(pinch_var, 1e-6)));
    float strength = WATER_WAVE_STRENGTH;
    s.normal = normalize(vec3(-strength * grad.x, max(1.0 - q * strength * pinch, 0.15), -strength * grad.y));
    s.height = h;
    s.mss *= strength * strength;
    s.rest = max(st.slopes * strength * strength - s.mss, 0.0);
    return s;
}

/*
    The slope a pixel shows on the average, seen along view (from the eye), where the slopes it does not resolve have the
    variance rest: a facet is seen by how much it faces the viewer, so those that do count more (for Gaussian slopes, that is
    s^2 P(m/s) / (m P(m/s) + s p(m/s)) more slope towards him, with m the tangent of the angle at which the resolved
    surface is seen, P and p the normal distribution and its density). Along the wind the slopes are a fifth higher.
*/
vec2 td_wave_seen_slope(vec2 grad, float rest, vec3 view, vec2 wind_dir) {
    vec2 away = view.xz / max(length(view.xz), 1e-3);
    float with = dot(away, wind_dir), s = sqrt(0.5 * rest * (1.0 + 0.2 * (2.0 * with * with - 1.0)));
    if (s < 1e-3) return grad;
    float m = abs(view.y) / max(length(view.xz), 1e-3) + dot(grad, away), x = m / s, more;
    if (x < -1.0) {
        more = 0.65 * s - m;
    } else {
        float below = 1.0 / (1.0 + exp(-1.7 * x));
        more = s * below / (x * below + 0.39894 * exp(-0.5 * x * x));
    }
    return grad + away * more;
}

/*
    Height (blocks) of the waves of the longest bands, to band last, that a pixel of the given footprint shows: for parallax and heave.
*/
float td_wave_height(TdWaveState st, vec2 p, int last, float footprint) {
    if (st.calm) return 0.0;
    float mpb = td_wave_mpb(), h = 0.0;
    int n = min(td_wave_bands(), last + 1);
    for (int b = 0; b < n; b++) {
        float sd = td_wave_sd(st, b, mpb);
        if (sd < 0.004) continue;
        TdBand k = td_wave_band(b);
        float lod = td_wave_lod(k, footprint);
        if (lod >= 4.0) break;
        h += sd * td_wave_sample(b, k, p, lod, td_wave_turned(st, b)).x;
    }
    return h;
}

/*
    Heave (blocks) of the water surface at sea level: the waves of 4 blocks and more, over water deep
    enough for them (2-4 x Hs), scaled by Photon's wave strength. Softly limited to 0.11 blocks up (the water's top
    sits 0.11 below a full block: higher, its edge would float above the next beach or bank block, whose side under
    a lowered surface is drawn) and 0.4 down. The vertex shaders move the surface by it; parallax takes it out.
*/
float td_wave_heave_of(TdWaveState st, vec2 p, vec3 scene, float surface_y) {
    if (uWaveCtl.z < 0.5 || abs(surface_y - uSeaLevelY) > 1.5) return 0.0;
    float hs = st.hs_total;
    if (st.calm || st.sea.depth <= 0.0 || hs < 0.05) return 0.0;
    float gate = smoothstep(2.0 * hs, 4.0 * hs, st.sea.depth);
    if (gate <= 0.0) return 0.0;
    float y = td_wave_height(st, p, TD_LAST_HEAVED, 2.0) * WATER_WAVE_STRENGTH;
    y = y > 0.0 ? 0.11 * tanh(y / 0.11) : 0.4 * tanh(y / 0.4);
#if defined LOD_MOD_ACTIVE && defined vsh   // (fragment callers, parallax, are within 32 blocks: no fade there)
    float fade = length(scene.xz) / far;
    gate *= exp2(-8.0 * fade * fade * fade);
#endif
    return y * gate;
}

// --- foam ---------------------------------------------------------------------------------------------------
// Foam in lines along the wind: threads a foot or two wide and some 10 m long that wind, lie in patches and end. (Drawn in the two
// nearest of 16 fixed directions: they fade, never sweep.)
float td_wave_streaks(vec2 world_xz, vec2 dir, float cover, float mpb, float footprint) {
    float a = atan(dir.y, dir.x) * (16.0 / 3.14159265);
    float a0 = floor(a), t = a - a0, far = smoothstep(0.3, 1.5, footprint * mpb), r = 0.0;
    vec2 q = (world_xz - 0.03 * uAirDriftXZ) * mpb;
    // (two fifths of the sea have them)
    float here = 0.55 * td_wave_vnoise(q / 9.0, 38u) + 0.45 * td_wave_vnoise(q / 40.0, 39u);
    float share = min(0.45, 2.3 * cover * smoothstep(0.35, 0.75, here));
    if (share < 1e-3 || far >= 1.0) return share;   // (their mean where no pixel shows them)
    // (above this lies that share of the noise)
    float above = 0.5 + 0.12 * sqrt(max(-2.0 * log(2.0 * share), 0.0));
    for (int j = 0; j < 2; j++) {
        float o = a0 + float(j);
        float ang = o * (3.14159265 / 16.0);
        vec2 e = vec2(cos(ang), sin(ang));
        uint salt = uint(int(mod(o, 16.0))) + 40u;
        vec2 c = vec2(dot(q, e), dot(q, vec2(-e.y, e.x)));
        c.y += 3.0 * td_wave_vnoise(c / vec2(17.0, 14.0), salt + 32u) + 0.9 * td_wave_vnoise(c / vec2(5.0, 4.0), salt + 48u);
        float n = 0.6 * td_wave_vnoise(c / vec2(16.0, 0.8), salt) + 0.4 * td_wave_vnoise(c / vec2(6.0, 0.33), salt + 16u);
        r += (j == 0 ? 1.0 - t : t) * smoothstep(above - 0.08, above + 0.06, n);
    }
    return mix(r, share, far);
}

/*
    Foam cover 0..1 at a pixel (p relative to the anchor, world_xz in blocks): whitecaps, streaks, surf (solid: the part
    of it that lies thick, whatever its pattern).
    Every band of waves breaks by itself, where a group of its waves is high enough and the longer waves press it together:
    from crests of a hundred metres to a hand's breadth of foam on a ripple. The foam stands along the crest, thick on its
    front; the crest runs on and leaves it behind, thinner and torn, until it is gone. Where in that life a place is follows
    from the wave's height there and its height a quarter of a wave later: together they give the height of the group (above a
    threshold it breaks) and how long ago its crest was here. The next shorter waves tear the foam's edge.
*/
float td_wave_foam_cover(TdWaveState st, TdWaveSurface s, vec2 p, vec2 world_xz, out float solid) {
    solid = 0.0;
    if (st.calm) return 0.0;
    float u = length(st.sea.u10);
    // the share of the sea under foam: for the wind (Monahan & O'Muircheartaigh 1980), less where the waves are still
    // young or short of fetch, which break without taking in much air (Zhao & Toba 2001, from u*^2 / (nu w_p))
    float cd = u < 11.0 ? 1.2e-3 : (0.49 + 0.065 * u) * 1e-3;
    float w = min(0.25, min(3.84e-6 * pow(u, 3.41), 3.88e-7 * pow(cd * u * u / (1.5e-5 * st.wp_ws), 1.09)));
    if (st.sea.hs_ws <= 0.0 || w < 1e-5) w = 0.0;
    // the wind draws old foam out in lines (Langmuir's circulation), seen from 7 m/s on
    float lined = w > 0.0 ? 0.4 * smoothstep(6.5, 15.0, u) : 0.0, bare = 1.0;
    for (int b = 0; b < TD_CAP_BANDS; b++) {
        float wb = w * (1.0 - lined) * st.caps[b];
        if (wb < 1e-6) continue;
        vec4 c = s.crest[b];
        float seen = 1.0 - smoothstep(1.2, 3.0, c.w), drawn = 0.0;
        if (seen > 0.0) {
            float tear = (b + 1 < TD_CAP_BANDS ? 0.55 * s.crest[b + 1].x : 0.0) + (b + 2 < TD_CAP_BANDS ? 0.45 * s.crest[b + 2].x : 0.0);
            // the height of a group is above r standard deviations for exp(-r^2 / 2) of the time (Longuet-Higgins 1952);
            // the longer and the shorter waves' part in it adds a tenth to the variance
            float r = sqrt(max(-2.22 * log(min(wb / TD_CAP_LIFE, 0.9)), 0.01));
            float high = length(c.xy) * (1.0 + clamp(2.0 * c.z, -0.4, 0.6)) + 0.45 * tear;
            float since = atan(c.y, c.x) + 0.4 * tear, soft = 0.5 * c.w;   // (radians of the wave since the crest; < 0: to come)
            float fresh = smoothstep(r - 0.05, r + 0.35, high) * smoothstep(-0.8 - soft, -0.55 + soft, since) * (1.0 - smoothstep(0.1 - soft, 0.8 + soft, since));
            float old = smoothstep(r - 0.4, r + 0.4, high) * smoothstep(-0.4, 0.3, since) * (1.0 - smoothstep(0.5, 2.9, since));
            drawn = max(fresh, 0.6 * old);
            solid = max(solid, fresh * fresh * seen);
        }
        bare *= 1.0 - mix(wb, drawn, seen);
    }
    float caps = 1.0 - bare, streak = 0.0;
    if (lined > 0.0) streak = td_wave_streaks(world_xz, st.wind_dir, min(0.5, 1.6 * lined * w), td_wave_mpb(), td_wave_footprint);
    // the share of the waves that break, each with the foam it leaves (about 5 x as long): where all of them do, half of the
    // water is white at a time, a row for each wave with clearer water between
    float surf = 0.5 * (1.0 - exp(-8.0 * st.qb));
    solid = max(solid, surf * surf) * clamp(uWaveCtl.x, 0.0, 1.0);
    return clamp(max(max(caps, 0.5 * streak), surf), 0.0, 1.0) * clamp(uWaveCtl.x, 0.0, 1.0);
}

#endif // TD_PHOTON_WAVES_INCLUDED
