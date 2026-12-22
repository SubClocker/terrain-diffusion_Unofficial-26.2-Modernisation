/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The surf: breakers, bores and swash the mod draws as its own mesh (SurfMesh / SurfRenderer) in Photon's water
    program, and the foam's look, which the open sea's whitecaps and the rivers' white water share.

    A vertex of the mesh is marked by the second component of mc_Entity (77). It brings, instead of a colour and light:
      colour r  foam cover 0..1, g air in the water 0..1, b thickness of the water behind the surface (4 blocks = 1),
             a  0..0.25: how far the mesh carries the sea's long waves itself (0.25: only ripples are added), 1: spray;
      uv        along the shore and across the wave (spray: the sprite's -1..1);
      light     the smooth normal, octahedral (td_photon_surf_vertex.glsl decodes them).

    Foam is a raft of bubbles that breaks up as it ages: a sheet, then a net of lines round growing holes, then threads
    (the edges of a cellular pattern: cover is the share of the surface, whatever the pattern). It lies still in the
    world while the waves pass under it, so on a wave's steep face it is drawn out upwards, as real foam is.
*/
#if !defined TD_PHOTON_SURF_INCLUDED
#define TD_PHOTON_SURF_INCLUDED

#if !defined TD_CAMERA_INT_DECLARED
#define TD_CAMERA_INT_DECLARED
uniform ivec3 cameraPositionInt;
uniform vec3 cameraPositionFract;
#endif

float td_foam_hash(ivec2 p, uint salt) {
    uint h = uint(p.x) * 0x8da6b343u ^ uint(p.y) * 0xd8163841u ^ salt * 0xcb1ab31fu;
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    h ^= h >> 15u;
    return float(h & 0xffffffu) * (1.0 / 16777215.0);
}

vec2 td_foam_hash2(ivec2 p, uint salt) {
    uint h = uint(p.x) * 0x8da6b343u ^ uint(p.y) * 0xd8163841u ^ salt * 0xcb1ab31fu;
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    h ^= h >> 15u;
    return vec2(float(h & 0xffffu), float(h >> 16u)) * (1.0 / 65535.0);
}

// Value noise with its gradient (yz) at cells per block k (whole numbers), exact at any distance from the origin.
vec3 td_foam_noise(vec2 scene_xz, int k, uint salt) {
    vec2 q = (cameraPositionFract.xz + scene_xz) * float(k);
    vec2 i = floor(q), f = q - i;
    ivec2 c = cameraPositionInt.xz * k + ivec2(i);
    vec2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0), du = 30.0 * f * f * (f * (f - 2.0) + 1.0);
    float a = td_foam_hash(c, salt), b = td_foam_hash(c + ivec2(1, 0), salt);
    float d = td_foam_hash(c + ivec2(0, 1), salt), e = td_foam_hash(c + ivec2(1, 1), salt);
    float k1 = b - a, k2 = d - a, k4 = a - b - d + e;
    return vec3(a + k1 * u.x + k2 * u.y + k4 * u.x * u.y, float(k) * du * (vec2(k1, k2) + k4 * u.yx));
}

// Distance from the edges of a cellular pattern (0 on an edge, about 0.5 in a cell's middle), k cells per block.
float td_foam_cells(vec2 scene_xz, vec2 warp, float k, uint salt) {
    int ki = max(int(k), 1);
    vec2 q = (cameraPositionFract.xz + scene_xz) * float(ki) + warp;
    vec2 i = floor(q), f = q - i;
    ivec2 c = cameraPositionInt.xz * ki + ivec2(i);
    float f1 = 8.0, f2 = 8.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            ivec2 o = ivec2(x, y);
            vec2 r = vec2(o) + td_foam_hash2(c + o, salt) - f;
            float d = dot(r, r);
            if (d < f1) { f2 = f1; f1 = d; }
            else if (d < f2) f2 = d;
        }
    }
    return sqrt(f2) - sqrt(f1);
}

/*
    Foam at a place: returns its cover there (0..1, the pattern), for a mean cover of density; relief gets the slope of
    its bubbly surface (x, z), light how bright its bubbles are against each other. footprint: the pixel's size (blocks).
*/
float td_foam(vec2 scene_xz, float density, float footprint, out vec2 relief, out float light) {
    relief = vec2(0.0);
    light = 1.0;
    if (density <= 0.004) return 0.0;
    vec3 big = td_foam_noise(scene_xz, 1, 61u);
    vec3 mid = td_foam_noise(scene_xz, 3, 62u);
    float near = 1.0 - smoothstep(0.05, 0.30, footprint);
    // patches: thicker here, thinner there
    float d = clamp(density * (0.55 + 0.9 * big.x), 0.0, 1.0);
    d = mix(d, 1.0, smoothstep(0.80, 1.0, density));
    vec2 warp = (big.yz * 0.30 + mid.yz * 0.10);
    float e1 = td_foam_cells(scene_xz, warp, 1.0, 63u);
    float cover = e1;
    if (near > 0.0) {
        float e2 = td_foam_cells(scene_xz + 0.05 * mid.yz, warp * 1.7, 3.0, 64u);
        cover = mix(e1, min(e1 * 0.75 + 0.12, 0.55 * e1 + 0.65 * e2), near);
    }
    // the share of the pattern below a threshold t is close to 1 - exp(-(t / 0.27)^1.35): the threshold for d of it
    float t = 0.27 * pow(-log(max(1.0 - 0.97 * d, 0.03)), 0.74);
    float soft = 0.05 + 0.10 * d + footprint * 0.5;
    float c = 1.0 - smoothstep(t - soft, t + soft, cover);
    c *= smoothstep(0.0, 0.06, d);
    // bubbles: lit from above, darker between the lumps
    vec3 fine = td_foam_noise(scene_xz, 9, 65u);
    float lump = mix(0.5, mid.x * 0.6 + fine.x * 0.4, near);
    relief = (mid.yz * 0.16 + fine.yz * 0.05 * near) * near;
    light = 0.74 + 0.42 * lump * mix(1.0, 0.6 + 0.4 * c, near);
    return c;
}

// Colour (reflectance) of the light that comes back out of water full of bubbles: the red goes first.
const vec3 TD_AERATED = vec3(0.17, 0.42, 0.40);

#if defined PROGRAM_GBUFFERS_WATER && defined fsh
in vec4 td_surf0;   // foam, air, thickness (blocks), kind
in vec4 td_surf1;   // u, v, 1 on the surf mesh, 1 spray
in vec3 td_surf_normal;

bool td_surf_on() { return td_surf1.z > 0.5; }

// The way through the water: no longer than the wave is thick there.
void td_surf_layer(inout float layer_dist, vec3 direction_world) {
    if (!td_surf_on()) return;
    float n = abs(dot(normalize(td_surf_normal), direction_world));
    layer_dist = min(layer_dist, td_surf0.z / max(n, 0.18));
}

// Spray: a puff of drops, each a dot of the noise that the puff thins out. False: nothing here.
bool td_surf_spray() {
    vec2 q = td_surf1.xy;
    float r = dot(q, q), a = td_surf0.x * (1.0 - smoothstep(0.1, 1.0, r));
    float k = 46.0;
    vec2 g = q * k * 0.5 + td_surf0.y * 37.0;
    float drops = td_foam_hash(ivec2(floor(g)), 71u);
    vec2 c = q * 4.0 + td_surf0.y * 11.0;
    vec2 ci = floor(c), cf = c - ci;
    cf = cf * cf * (3.0 - 2.0 * cf);
    float clump = mix(mix(td_foam_hash(ivec2(ci), 72u), td_foam_hash(ivec2(ci) + ivec2(1, 0), 72u), cf.x),
                      mix(td_foam_hash(ivec2(ci) + ivec2(0, 1), 72u), td_foam_hash(ivec2(ci) + ivec2(1, 1), 72u), cf.x), cf.y);
    return drops < a * smoothstep(0.25, 0.75, clump) * 1.5;
}

/*
    Light through a wave: sunlight that enters the crest's back comes out of its face towards the viewer, green, the
    brighter the thinner the water and the more the viewer looks towards the sun; and the sky's light through it.
    sun: the sunlight here; LoV: the cosine between the light's and the viewer's directions (-1: towards the sun); NoL:
    the surface's towards the light (the light comes in at the other side: most where this side faces away from it).
*/
vec3 td_surf_glow(vec3 sun, vec3 sky, float LoV, float NoL, vec3 absorption) {
    if (!td_surf_on() || td_surf1.w > 0.5) return vec3(0.0);
    float steep = 1.0 - smoothstep(0.55, 0.97, normalize(td_surf_normal).y);
    float th = td_surf0.z;
    vec3 through = exp(-absorption * (0.6 + 1.6 * th));
    float toward = clamp(0.5 - 0.5 * LoV, 0.0, 1.0);
    float phase = (0.05 + 0.55 * pow(toward, 5.0)) * (1.0 - 0.6 * clamp(NoL, 0.0, 1.0));
    float mass = 1.0 - exp(-1.8 * th);
    return (sun * phase + sky * 0.10) * through * vec3(0.55, 1.0, 0.86) * mass * steep * (1.0 - 0.8 * td_surf0.x);
}
#endif

#endif // TD_PHOTON_SURF_INCLUDED
