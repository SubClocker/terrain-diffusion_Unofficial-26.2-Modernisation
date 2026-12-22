/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Wind waves on the sea and on lakes, from the regional weather's sea state.

    The surface is a sum of trochoidal (Gerstner) waves whose wavenumber vectors the mod draws at random
    (WaveField: log-stratified wavelengths, jittered directions, 64-bit seeds), so the sum has no period:
    nothing repeats however far one looks. Each wave keeps its wavelength and the frequency the dispersion of
    gravity-capillary waves gives it (w^2 = g k + (sigma/rho) k^3, in real seconds); the mod keeps its phase
    in double precision against an integer anchor near the camera, so the waves never jump: not when the
    wind changes, not after an hour, not thousands of kilometres out. Wave time is the client's own clock
    (real seconds, stopped while paused), not the server's game time.
    How high each wave is comes from the sea state where it is (uSeaStateTex, one texel per 64 blocks at
    scale 8, remembered by the mod from page to page and blended between pages):
      - the wind sea: Hs and Tp grown by the wind over its fetch and duration (SPM 1984), a JONSWAP spectrum with
        Goda's normalisation (its Hs is exact here: the sum is renormalised per pixel) and Mitsuyasu's
        directional spreading around the wind;
      - swell: what is left of earlier wind seas after the wind dropped or turned;
      - any water in wind (a river, a pond, a cove) has at least the sea of a 200 m fetch;
      - short waves and ripples: an equilibrium range (Toba) driven by the friction velocity of the wind now,
        gusts included, so ripples and cat's-paws follow the gusts within seconds; none below 1-2 m/s
        (glassy water, Kahma & Donelan 1988).
    Over shallow water the waves shoal (energy flux kept, Fenton & McKee's dispersion) and are limited by
    breaking (Hs <= 0.55 h); breaking waves leave surf foam (Baldock et al. 1998). Whitecaps cover the share
    of the sea Monahan & O'Muircheartaigh (1980) measured, where the surface is most compressed (the
    Jacobian of the dominant trochoids); from Beaufort 7 on, foam lies in streaks along the wind.
    Waves shorter than two pixels are left out (no shimmer far off); their slopes roughen the surface
    instead, to the Cox & Munk (1954) total, which is what gives the sun's glitter its width at a distance.
    Without the regional weather, outside the overworld, on flowing water or with the setting off, Photon's
    own waves are drawn.

    The water depth is the cell's mean depth over its water (sent by the server), and the pixel's own depth
    to the bed behind it where that is not far shallower (depthtex1 also holds swimmers, mobs and kelp).
    Known limits: wavelengths do not shorten and waves do not turn (refract) over shallow water (depth acts on
    their height only); swell from distant storms is not modelled; heave of the water surface is limited to
    0.11 blocks up (so the water's edge stays below the shore block's top) and 0.4 down, larger waves are carried
    by the normals and parallax; seas whose direction is far from the sea at the player are drawn with fewer waves.
*/
#if !defined TD_PHOTON_WAVES_INCLUDED
#define TD_PHOTON_WAVES_INCLUDED

uniform sampler2D uWaveTex;      // 128 x 2: (kx, kz rad/block, phase, w rad/s), (bin measure, wavelength blocks, weight, set)
uniform sampler2D uSeaStateTex;  // the AIR page's cells, 3 blocks high: (Hs, Tp, U10x, U10z), (Hs swell, Tp swell, wind sea dir), (swell dir, water kind, depth m)
uniform vec4 uSeaStateBox;       // its NW corner (xy, blocks) and size (zw, blocks); 0 = none
uniform vec4 uWaveSets;          // x sea components, y ripple components, z max components per pixel, w 1 = on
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
const float TD_TOBA = 0.06;      // equilibrium-range constant (Toba 1973 form S = a g u* w^-4; 0.02-0.11 in the literature)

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
    return vec2(cameraPositionInt.xz) + (cameraPositionFract.xz + scene_xz);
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
            size.y /= 3;
            vec2 h = 0.5 / vec2(size);
            vec2 q = clamp(uv, h, 1.0 - h);
            vec4 a = textureLod(uSeaStateTex, vec2(q.x, q.y / 3.0), 0.0);
            vec4 b = textureLod(uSeaStateTex, vec2(q.x, (q.y + 1.0) / 3.0), 0.0);
            vec4 c = textureLod(uSeaStateTex, vec2(q.x, (q.y + 2.0) / 3.0), 0.0);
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
float td_wave_spread_norm(float s) { return sqrt(s * 0.0795775) * (1.0 + 0.125 / s); }

// JONSWAP (Goda) S(w) times Mitsuyasu's D(theta) for a sea of peak wp, Hs hs going along dir.
float td_wave_density(float w, vec2 d, float wp, float hs, float gamma_log2, float beta, vec2 dir, float smax, float s_fixed) {
    float x = wp / w;
    float x4 = x * x; x4 *= x4;
    float sig = w <= wp ? 0.07 : 0.09;
    float r = (w - wp) / (sig * wp);
    float S = beta * hs * hs * x4 / w * exp(-1.25 * x4) * exp2(gamma_log2 * exp(-0.5 * r * r));
    float q = w / wp;
    float s = s_fixed > 0.0 ? s_fixed : clamp(q < 1.0 ? smax * q * q * q * q * q : smax * pow(q, -2.5), 0.5, 80.0);
    float c = 0.5 + 0.5 * dot(d, dir);   // cos^2 of half the angle
    return S * td_wave_spread_norm(s) * pow(max(c, 0.0), s);
}

// The equilibrium range S = a g u* w^-4, spread broadly (s = 1) around the wind, from 1.5-3 x the wind sea's
// peak up (below, the JONSWAP peak holds: Kahma 1981, Donelan et al. 1985).
float td_wave_toba(float w, vec2 d, float ustar, vec2 dir, float wp) {
    float c = 0.5 + 0.5 * dot(d, dir);
    float w2 = w * w;
    return TD_TOBA * TD_WG * ustar / (w2 * w2) * td_wave_spread_norm(1.0) * max(c, 0.0) * smoothstep(1.5 * wp, 3.0 * wp, w);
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
struct TdWaveState {
    TdSea sea;
    float wp_ws, wp_sw, lg_ws, beta_ws, smax;   // peaks, log2(gamma), Goda's beta, Mitsuyasu's s_max
    float norm_ws, norm_sw;                      // renormalisation to the exact Hs
    float scale;                                 // shelter x depth-limited breaking
    float depth_m;                               // < 0 unknown
    float ustar, onset;                          // friction velocity with gusts, onset of wind waves
    float tail;                                  // share of the equilibrium range drawn (Cox & Munk's slopes)
    vec2 wind_dir;
    float qb;                                    // fraction of breaking waves (surf)
    float hs_total;                              // Hs after shoaling and breaking (m)
    bool calm;                                   // no waves at all (glassy water): nothing to sum
};

int td_wave_sea_count() { return int(min(uWaveSets.x, uWaveSets.z)); }
int td_wave_ripple_count() { return int(uWaveSets.y); }

vec4 td_wave_k(int i) { return texelFetch(uWaveTex, ivec2(i, 0), 0); }
vec4 td_wave_m(int i) { return texelFetch(uWaveTex, ivec2(i, 1), 0); }

// Energy of sea component i (m^2) going along d, both seas, before the renormalisation (wind sea in x, swell in y).
vec2 td_wave_energy(TdWaveState st, vec4 k, vec2 d, vec4 m) {
    vec2 e = vec2(0.0);
    float wgt = m.x * m.z * m.z;
    if (st.sea.hs_ws > 0.0) e.x = td_wave_density(k.w, d, st.wp_ws, st.sea.hs_ws, st.lg_ws, st.beta_ws, st.sea.dir_ws, st.smax, 0.0) * wgt;
    // swell: a narrower spectrum (gamma 5) and spreading of an older sea (s 15)
    if (st.sea.hs_sw > 0.0) e.y = td_wave_density(k.w, d, st.wp_sw, st.sea.hs_sw, 2.3219, 0.1787, st.sea.dir_sw, 0.0, 15.0) * wgt;
    return e;
}

/*
    The sea at one pixel. footprint: the pixel's size on the water (blocks); full: also the share of the short waves
    drawn (Cox & Munk's cap, over the components the pixel draws), else a typical share (heave, which uses only
    waves of 4 blocks and more).
*/
TdWaveState td_wave_prepare_sea(TdSea sea, vec2 scene_xz, float depth_blocks, float skylight, float footprint, bool full) {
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
    float age = u / (TD_WG / st.wp_ws);
    float gamma = 1.0 + 2.3 * td_lstep(0.83, 3.0, age);
    st.lg_ws = log2(gamma);
    st.beta_ws = 0.0624 / (0.230 + 0.0336 * gamma - 0.185 / (1.9 + gamma)) * (1.094 - 0.01915 * log(gamma));
    st.smax = clamp(11.5 * pow(max(st.wp_ws * u / TD_WG, 1e-3), -2.5), 2.0, 40.0);

    // gusts: cat's-paws, patches of stronger wind (100-300 m) drifting with the air
    float gust = clamp(uWaveCtl.y, 0.0, 1.0);
    vec2 gq = td_wave_p(scene_xz) * (mpb / 220.0) + uWaveNoise2.xy;
    float cats_paw = 0.65 * td_wave_vnoise_p(gq, 11u) + 0.35 * td_wave_vnoise_p(gq * 2.0 + 17.0, 12u);
    float u_eff = u * max(0.0, 1.0 + 1.6 * gust * (cats_paw - 0.5));
    float cd = u_eff < 11.0 ? 1.2e-3 : (0.49 + 0.065 * u_eff) * 1e-3;
    st.ustar = sqrt(cd) * u_eff;
    st.onset = smoothstep(1.0, 2.0, u_eff);

    st.norm_ws = 0.0; st.norm_sw = 0.0; st.tail = 0.0; st.qb = 0.0; st.hs_total = 0.0;
    // Photon's shelter: little wind where little sky is seen (pools under roofs, caves)
    float shelter = td_lstep(0.6, 1.0, skylight);
    st.scale = shelter;
    st.calm = st.sea.hs_ws + st.sea.hs_sw < 1e-3 && st.onset * shelter <= 0.0;
    if (st.calm) return st;

    // one pass over the components: renormalise each sea to its Hs over those that carry its energy (to 4 x its
    // peak), and sum the slopes of those this pixel draws (for Cox & Munk's cap)
    float wmax = 4.0 * min(st.sea.hs_ws > 0.0 ? st.wp_ws : 100.0, st.sea.hs_sw > 0.0 ? st.wp_sw : 100.0);
    float f2 = 2.0 * max(footprint, 1e-4);
    vec2 e = vec2(0.0), es = vec2(0.0), mss_raw = vec2(0.0);
    float mss_eq = 0.0;
    int n = td_wave_sea_count();
    bool shallow = st.depth_m >= 0.0;
    for (int i = 0; i < n; i++) {
        vec4 k = td_wave_k(i);
        vec4 m = td_wave_m(i);
        bool band = k.w <= wmax, drawn = full && m.y >= f2;
        if (!band && !drawn) break;   // sorted by falling wavelength: neither holds further on
        float kl = length(k.xy);
        if (kl < 1e-6) continue;
        vec2 d = k.xy / kl;
        vec2 ei = td_wave_energy(st, k, d, m);
        if (band) {
            e += ei;
            float ks = shallow ? td_wave_shoal(kl / mpb, st.depth_m) : 1.0;
            es += ei * ks * ks;
        }
        if (drawn) {
            float k2 = kl * kl / (mpb * mpb);   // (rad/m)^2
            mss_raw += k2 * ei;
            mss_eq += k2 * td_wave_toba(k.w, d, st.ustar, st.wind_dir, st.wp_ws) * m.x * m.z * m.z;
        }
    }
    vec2 target = vec2(st.sea.hs_ws * st.sea.hs_ws, st.sea.hs_sw * st.sea.hs_sw) / 16.0;
    st.norm_ws = e.x > 1e-12 ? clamp(target.x / e.x, 0.33, 3.0) : 0.0;
    st.norm_sw = e.y > 1e-12 ? clamp(target.y / e.y, 0.33, 3.0) : 0.0;
    // The equilibrium range's slopes, summed down to the shortest waves drawn, would exceed what Cox & Munk
    // (1954) measured: its constant is uncertain (0.02-0.11) and real spectra fall off faster towards the
    // capillaries. Scale it so the waves drawn hold the slopes of Cox & Munk's slick sea (the short capillaries
    // damped), mss = 0.008 + 1.56e-3 U; the clean-sea rest becomes roughness.
    if (full) {
        int nr = td_wave_ripple_count();
        int base = int(uWaveSets.x);
        for (int j = 0; j < nr; j++) {
            vec4 m = td_wave_m(base + j);
            if (m.y < f2) break;
            vec4 k = td_wave_k(base + j);
            float kl = length(k.xy);
            if (kl < 1e-6) continue;
            mss_eq += kl * kl / (mpb * mpb) * td_wave_toba(k.w, k.xy / kl, st.ustar, st.wind_dir, st.wp_ws) * m.x;
        }
        mss_eq *= st.onset;
        float mss_seas = st.norm_ws * mss_raw.x + st.norm_sw * mss_raw.y;
        float mss_cap = min(0.008 + 1.56e-3 * u_eff, 0.003 + 5.12e-3 * u_eff);
        st.tail = mss_eq > 1e-9 ? clamp((mss_cap - mss_seas) / mss_eq, 0.0, 1.0) : 1.0;
    } else {
        st.tail = 0.15;   // what the cap gives near the camera (0.10-0.24 for 5-25 m/s)
    }
    float hs_shoaled = 4.0 * sqrt(st.norm_ws * es.x + st.norm_sw * es.y);
    float brk = 1.0;
    if (shallow && hs_shoaled > 1e-3) {
        brk = min(1.0, 0.55 * st.depth_m / hs_shoaled);
        // Baldock et al. (1998): share of waves breaking, H_b = 0.78 h, H_rms = Hs / sqrt 2
        float ratio = 0.78 * st.depth_m * 1.41421 / hs_shoaled;
        st.qb = exp(-ratio * ratio);
    }
    st.hs_total = hs_shoaled * brk;
    st.scale = brk * shelter;
    st.onset *= shelter;
    return st;
}

// Amplitude (blocks) of sea component i at this pixel, with its shoaling (x); y the part of it the wind drives now
// (the wind sea and the short waves in equilibrium with the wind: what whitecaps break from).
vec2 td_wave_amp_sea(TdWaveState st, vec4 k, vec2 d, vec4 m, float mpb) {
    vec2 e = td_wave_energy(st, k, d, m);
    float ews = st.norm_ws * e.x;
    float en = ews + st.norm_sw * e.y;
    // short waves in equilibrium with the wind now (gusts), where above the seas' own
    float et = td_wave_toba(k.w, d, st.ustar, st.wind_dir, st.wp_ws) * m.x * m.z * m.z * st.onset * st.tail;
    float ent = max(en, et);
    float ks = st.depth_m >= 0.0 ? td_wave_shoal(length(k.xy) / mpb, st.depth_m) : 1.0;
    float a = sqrt(2.0 * ent) * ks * st.scale / mpb;
    float forced = ent > 0.0 ? max(ews, et) / ent : 0.0;
    return vec2(a, a * sqrt(forced));
}

float td_wave_amp_ripple(TdWaveState st, vec4 k, vec2 d, vec4 m, float mpb) {
    float en = td_wave_toba(k.w, d, st.ustar, st.wind_dir, st.wp_ws) * m.x * st.onset * st.tail;
    return sqrt(2.0 * en) * st.scale / mpb;
}

// --- the surface -----------------------------------------------------------------------------------------
struct TdWaveSurface {
    vec3 normal;      // world space, up
    float height;     // blocks
    float jacobian;   // area of the wind-driven dominant waves' surface over its rest area (< 1: compressed, crests)
    float sigma_j;    // standard deviation of the Jacobian
    float mss;        // mean square slope of the waves drawn
    float peak_res;   // 1 when the peak waves are drawn (not below the pixel)
};

// Sum of the waves at p (relative to the anchor), band-limited to the footprint (blocks).
TdWaveSurface td_wave_surface(TdWaveState st, vec2 p, float footprint) {
    TdWaveSurface s;
    s.normal = vec3(0.0, 1.0, 0.0);
    s.height = 0.0; s.jacobian = 1.0; s.sigma_j = 0.0; s.mss = 0.0; s.peak_res = 0.0;
    if (st.calm) return s;
    float mpb = td_wave_mpb();
    float f = max(footprint, 1e-4);
    vec2 grad = vec2(0.0);
    float h = 0.0, sxx = 0.0, szz = 0.0, sxz = 0.0, sum_ka = 0.0, mss = 0.0;
    // whitecaps: the dominant waves the wind drives now (to 2.5 x the wind sea's peak; Banner et al. 2000), not swell
    float dxx = 0.0, dzz = 0.0, dxz = 0.0, dmss = 0.0;
    float w_dom = 2.5 * st.wp_ws;
    int n = td_wave_sea_count();
    for (int i = 0; i < n; i++) {
        vec4 m = td_wave_m(i);
        if (m.y < 2.0 * f) break;
        vec4 k = td_wave_k(i);
        float kl = length(k.xy);
        if (kl < 1e-6) continue;
        vec2 d = k.xy / kl;
        vec2 a = td_wave_amp_sea(st, k, d, m, mpb) * smoothstep(2.0 * f, 4.0 * f, m.y);
        if (a.x <= 0.0) continue;
        float phase = dot(k.xy, p) + k.z;
        float sn = sin(phase), cs = cos(phase);
        float ka = kl * a.x;
        h += a.x * sn;
        grad += ka * d * cs;
        sxx += ka * d.x * d.x * sn; szz += ka * d.y * d.y * sn; sxz += ka * d.x * d.y * sn;
        sum_ka += ka;
        mss += 0.5 * ka * ka;
        if (k.w <= w_dom) {
            float kw = kl * a.y;
            dxx += kw * d.x * d.x * sn; dzz += kw * d.y * d.y * sn; dxz += kw * d.x * d.y * sn;
            dmss += 0.5 * kw * kw;
        }
    }
    int nr = td_wave_ripple_count();
    int base = int(uWaveSets.x);
    for (int j = 0; j < nr; j++) {
        vec4 m = td_wave_m(base + j);
        if (m.y < 2.0 * f) break;
        vec4 k = td_wave_k(base + j);
        float kl = length(k.xy);
        if (kl < 1e-6) continue;
        vec2 d = k.xy / kl;
        float a = td_wave_amp_ripple(st, k, d, m, mpb) * smoothstep(2.0 * f, 4.0 * f, m.y);
        if (a <= 0.0) continue;
        float phase = dot(k.xy, p) + k.z;
        float sn = sin(phase), cs = cos(phase);
        float ka = kl * a;
        h += a * sn;
        grad += ka * d * cs;
        sxx += ka * d.x * d.x * sn; szz += ka * d.y * d.y * sn; sxz += ka * d.x * d.y * sn;
        sum_ka += ka;
        mss += 0.5 * ka * ka;
    }
    // trochoids: crests sharpen (Q = 1, the exact Lagrangian wave), held back where they would loop over
    float q = sum_ka > 0.9 ? 0.9 / sum_ka : 1.0;
    float strength = WATER_WAVE_STRENGTH;
    grad *= strength;
    s.normal = normalize(vec3(-grad.x, 1.0 - q * strength * (sxx + szz), -grad.y));
    float jxx = 1.0 - q * dxx, jzz = 1.0 - q * dzz, jxz = -q * dxz;
    s.jacobian = jxx * jzz - jxz * jxz;   // of the dominant waves
    s.sigma_j = q * sqrt(dmss);  // J ~ 1 - q sum(ka sin): variance q^2 sum((ka)^2)/2
    s.height = h;
    s.mss = mss * strength * strength;
    float lp = st.sea.tp_ws > 0.05 ? TD_WG * st.sea.tp_ws * st.sea.tp_ws / 6.2831853 / mpb : 0.0;
    s.peak_res = smoothstep(2.0 * f, 4.0 * f, lp);
    return s;
}

// Height (blocks) of the first n_max sea waves of min_len to max_len blocks (longest first, no ripples), for
// parallax and heave. Only the waves summed count towards n_max.
float td_wave_height(TdWaveState st, vec2 p, int n_max, float min_len, float max_len) {
    if (st.calm) return 0.0;
    float mpb = td_wave_mpb();
    float h = 0.0;
    int n = td_wave_sea_count(), got = 0;
    for (int i = 0; i < n && got < n_max; i++) {
        vec4 m = td_wave_m(i);
        if (m.y < min_len) break;
        if (m.y > max_len) continue;
        vec4 k = td_wave_k(i);
        float kl = length(k.xy);
        if (kl < 1e-6) continue;
        h += td_wave_amp_sea(st, k, k.xy / kl, m, mpb).x * sin(dot(k.xy, p) + k.z);
        got++;
    }
    return h;
}

/*
    Heave (blocks) of the water surface at sea level: the 8 longest waves of 4 blocks and more, over water deep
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
    float y = td_wave_height(st, p, 8, 4.0, 1e9) * WATER_WAVE_STRENGTH;
    y = y > 0.0 ? 0.11 * tanh(y / 0.11) : 0.4 * tanh(y / 0.4);
#if defined LOD_MOD_ACTIVE && defined vsh   // (fragment callers, parallax, are within 32 blocks: no fade there)
    float fade = length(scene.xz) / far;
    gate *= exp2(-8.0 * fade * fade * fade);
#endif
    return y * gate;
}

// --- foam ---------------------------------------------------------------------------------------------------
float td_wave_streaks(vec2 world_xz, vec2 dir, float cover, float mpb) {
    // windrows 10-50 m apart, drawn in the two nearest of 16 fixed orientations (they fade, never sweep)
    float a = atan(dir.y, dir.x) * (16.0 / 3.14159265);
    float a0 = floor(a), t = a - a0;
    vec2 q = (world_xz - 0.03 * uAirDriftXZ) * (mpb / 30.0);
    float r = 0.0;
    for (int j = 0; j < 2; j++) {
        float o = a0 + float(j);
        float ang = o * (3.14159265 / 16.0);
        vec2 e = vec2(cos(ang), sin(ang));
        uint salt = uint(int(mod(o, 16.0))) + 40u;
        vec2 c = vec2(dot(q, e) / 8.0, dot(q, vec2(-e.y, e.x)));
        float nse = 0.6 * td_wave_vnoise(c, salt) + 0.4 * td_wave_vnoise(c * vec2(2.1, 2.7) + 5.3, salt + 16u);
        float v = smoothstep(1.0 - cover - 0.06, 1.0 - cover + 0.06, nse);
        r += (j == 0 ? 1.0 - t : t) * v;
    }
    return r;
}

// Foam cover 0..1 at a pixel (p relative to the anchor, world_xz in blocks): whitecaps, streaks, surf.
float td_wave_foam_cover(TdWaveState st, TdWaveSurface s, vec2 p, vec2 world_xz) {
    if (st.calm) return 0.0;
    float u = length(st.sea.u10);
    float w = min(0.25, 3.84e-6 * pow(u, 3.41));        // Monahan & O'Muircheartaigh (1980), over the open sea
    // over a short fetch the waves are short and break less: W goes with (u*^2 / (nu wp))^1.09 (Zhao & Toba 2001)
    w *= pow(clamp(st.sea.tp_ws * TD_WG / (8.134 * max(u, 0.5)), 0.0, 1.0), 1.09);
    float caps = w;
    if (s.sigma_j > 1e-3 && w > 1e-5) {
        // the edge of the foam is torn (bubbles, spray): the threshold wanders by noise of 1-3 m, which travels
        // with the breaking crests (uWaveNoise)
        float mpb = td_wave_mpb();
        float lace = 0.67 * td_wave_vnoise_p(p * (mpb / 2.5) + uWaveNoise.xy, 21u)
                   + 0.33 * td_wave_vnoise_p(p * (mpb / 0.8) + uWaveNoise.zw, 22u) - 0.5;
        float jt = 1.0 + s.sigma_j * (td_wave_probit(w) + lace);
        float drawn = 1.0 - smoothstep(jt - 0.15 * s.sigma_j, jt + 0.15 * s.sigma_j, s.jacobian);
        caps = mix(w, drawn, s.peak_res);
    }
    caps *= st.sea.hs_ws > 0.0 ? 1.0 : 0.0;
    float streak = 0.0;
    // foam blown in streaks along the wind from Beaufort 7 (14 m/s) on, well marked from 8 (17 m/s)
    if (u > 12.0) streak = td_wave_streaks(world_xz, st.wind_dir, min(0.5, w) * smoothstep(12.0, 17.0, u), td_wave_mpb());
    float surf = clamp(5.0 * st.qb, 0.0, 0.9);             // breaking plus the foam it leaves (about 5 x as long)
    return clamp(max(max(caps, 0.6 * streak), surf), 0.0, 1.0) * clamp(uWaveCtl.x, 0.0, 1.0);
}

#endif // TD_PHOTON_WAVES_INCLUDED
