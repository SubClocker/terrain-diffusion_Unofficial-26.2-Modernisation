/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The surf: breakers, bores and swash the mod draws as its own mesh (SurfMesh / SurfRenderer) in Photon's water
    program, and the foam's look, which the open sea's whitecaps and the rivers' white water share.

    A vertex of the mesh is marked by the fourth component of at_tangent (64 of 127). It brings, instead of a colour and light:
      colour r  foam cover 0..1, g air in the water 0..1, b thickness of the water behind the surface (12 b^2 blocks; spray: the puff's size),
             a  0..0.25: how far the mesh carries the sea's long waves itself (0.25: only ripples are added),
             0.25..0.49: the froth on it moves along with the wave, at 0..8 blocks/s; 0.55: the water on the sand (g is
             then the distance to the edge of what is wet: 0.5 + blocks / 8); 1: spray;
      uv        along the shore and across the wave (spray: the sprite's -1..1);
      light     the smooth normal, octahedral (td_photon_surf_vertex.glsl decodes them).

    Foam is a raft of bubbles that breaks up as it ages: a sheet, then a net of lines round growing holes, then threads
    (the edges of a cellular pattern: cover is the share of the surface, whatever the pattern). It lies still in the
    world while the waves pass under it, so on a wave's steep face it is drawn out upwards, as real foam is.
*/
#if !defined TD_PHOTON_SURF_INCLUDED
#define TD_PHOTON_SURF_INCLUDED

#include "/include/td/td_photon_lee.glsl"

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

// Value noise with cells of 1 << shift blocks.
float td_foam_patches(vec2 scene_xz, int shift, uint salt) {
    ivec2 whole = cameraPositionInt.xz >> shift, rest = cameraPositionInt.xz - (whole << shift);
    vec2 q = (vec2(rest) + cameraPositionFract.xz + scene_xz) / float(1 << shift);
    vec2 i = floor(q), f = q - i;
    ivec2 c = whole + ivec2(i);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(td_foam_hash(c, salt), td_foam_hash(c + ivec2(1, 0), salt), f.x),
               mix(td_foam_hash(c + ivec2(0, 1), salt), td_foam_hash(c + ivec2(1, 1), salt), f.x), f.y);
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
    vec3 n1 = td_foam_noise(scene_xz, 1, 61u), n2 = td_foam_noise(scene_xz, 1, 66u);
    vec3 n3 = td_foam_noise(scene_xz, 3, 62u);
    float near = 1.0 - smoothstep(0.04, 0.22, footprint);
    // patches: thicker here, thinner there
    float large = 0.55 * td_foam_patches(scene_xz, 2, 58u) + 0.45 * td_foam_patches(scene_xz + 0.5 * vec2(n1.x, n2.x), 1, 59u);
    float d = clamp(density * (0.16 + 0.55 * mix(n1.x, n3.x, 0.35) + 1.5 * smoothstep(0.25, 0.80, large)), 0.0, 1.0);
    d = mix(d, 1.0, smoothstep(0.82, 1.0, density));
    // thin foam comes in shreds
    d *= mix(smoothstep(0.18, 0.62, n3.x * 0.6 + n1.x * 0.4), 1.0, smoothstep(0.15, 0.6, d));
    // the net, pulled out of shape by the eddies under it
    vec2 warp = vec2(n1.x, n2.x) * 1.5 + 0.55 * vec2(n3.x, td_foam_noise(scene_xz, 2, 67u).x);
    float e = td_foam_cells(scene_xz, warp, 2.0, 63u), fine = 0.5, cover = e;
    if (near > 0.0) {
        float e2 = td_foam_cells(scene_xz, 2.0 * warp, 5.0, 64u), e3 = td_foam_cells(scene_xz, vec2(n3.x), 13.0, 65u);
        fine = td_foam_noise(scene_xz, 11, 68u).x;
        // a smaller net in the lines and the thinner water of the large one, and the bubbles' own holes
        cover = mix(e, min(e + 0.22 * (fine - 0.5), 0.45 * e + 0.45 * e2 + 0.10) + 0.42 * max(e2 - 0.24, 0.0) + 0.14 * (0.40 - e3), near);
    }
    // the share of the pattern below a threshold t is close to 1 - exp(-(t / 0.27)^1.35): the threshold for d of it
    float t = 0.27 * pow(-log(max(1.0 - 0.97 * d, 0.03)), 0.74);
    float soft = 0.03 + 0.07 * d + footprint * 0.4;
    float c = 1.0 - smoothstep(t - soft, t + soft, cover);
    // thin foam is a veil, thick foam a cushion of bubbles
    c *= smoothstep(0.0, 0.05, d) * (0.62 + 0.38 * smoothstep(0.0, 0.16, t - cover));
    float lump = 0.6 * n3.x + 0.4 * fine;
    relief = (n3.yz * 0.10 + near * 0.05 * td_foam_noise(scene_xz, 7, 69u).yz) * c * near;
    light = 0.86 + 0.20 * mix(0.5, lump, near);
    return c;
}

// Colour (reflectance) of the light that comes back out of water full of bubbles: the red goes first.
const vec3 TD_AERATED = vec3(0.21, 0.40, 0.37);

#if defined PROGRAM_GBUFFERS_WATER && defined fsh
in vec4 td_surf0;   // foam, air, thickness (blocks), kind
in vec4 td_surf1;   // u, v, 1 on the surf mesh (spray: 1 + the size of the puff), 1 spray (on the sand: -1 - its g)
in vec3 td_surf_normal;
in vec2 td_surf_drift;   // how far the waves have carried the water here from its place (x, z, blocks); on the sand: td_surf_ahead, and which wave's line it is
in vec3 td_surf_bed;     // the ground's colour (its reflectance) as it lies wet under the water
in float td_surf_thrown; // above 0 where a point of the thrown lip is near (SurfMesh)

// (the grain of the spray's mist changes from frame to frame: temporal anti-aliasing makes it smooth)
#if !defined TD_SURF_FRAME   // (the program declares the frame counter)
#define TD_SURF_FRAME float(frameCounter & 63)
#endif

// (the waves' clock, s: the river texture's uniform carries it)
#if !defined TD_SURF_CLOCK
#define TD_SURF_CLOCK (3.2 * uRiverBox.w)
#endif

bool td_surf_on() { return td_surf1.z > 0.5; }
bool td_surf_sand() { return td_surf1.w < -0.5; }

// How far this is the thrown lip: the mesh says where (td_surf_thrown: a crest that crosses the sheet's border has the lip's
// number somewhere, too), its kind is near 0.12, and it is thin or high over the sea's level (td_surf_layer tells), as its
// thick root is and all of it before it is thrown.
float td_surf_hangs = 0.0;
// (and whether it lies on its ground, with no air under it: over a flat beach the sheet's border is as thin as a lip)
float td_surf_rests = 0.0;
float td_surf_lip() {
    return step(0.001, td_surf_thrown) * (1.0 - td_surf_rests) * smoothstep(0.05, 0.11, td_surf0.w) * (1.0 - smoothstep(0.125, mix(0.17, 0.25, td_surf_hangs), td_surf0.w)) * max(1.0 - smoothstep(0.8, 1.6, td_surf0.z), td_surf_hangs);
}

// Photon looks straight through the water at what is drawn behind it. At a flat view that line passes over the edge of
// a ledge or down along the falling ground and ends far away or in the sky, where the light itself, bent downwards by the
// water, comes from the ground close below: how far the line misses it (0..1), the bent way through the water (blocks),
// and what is left of the refraction's offset, which Photon makes as long as the straight line.
float td_surf_missed = 0.0, td_surf_way = 0.0, td_surf_bent = 1.0;
// (the ground there: how deep it lies, blocks, and its reflectance; how much of it is the sheet's own)
float td_bed_deep = 0.0, td_bed_own = 1.0;
vec3 td_bed_colour = vec3(0.44, 0.42, 0.30);
float td_wave_way = 0.0;   // the way through the water that the waves are told their depth by (blocks)

float td_surf_front = 8.0;   // (on the sand:) how far this is behind the line the running water ends in (blocks; outside it negative)
float td_surf_veil = 0.0;    // how much of what is drawn behind the lip it hides
float td_surf_eye = 100.0;   // how far this is from the eye (blocks)
float td_surf_up = 0.0;      // (spray:) above the horizon, where the sky is behind it
float td_surf_behind = 0.0;  // cosine between the surface's direction and the line of sight: above 0 it is seen from inside the water

float td_surf_vnoise(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    ivec2 c = ivec2(i);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(td_foam_hash(c, salt), td_foam_hash(c + ivec2(1, 0), salt), f.x),
               mix(td_foam_hash(c + ivec2(0, 1), salt), td_foam_hash(c + ivec2(1, 1), salt), f.x), f.y);
}

// Water runs out over sand in rounded tongues that meet in notches (0 there, up to 1 between them), no two alike.
float td_surf_tongues(float u, uint salt) {
    u += 0.9 * td_surf_vnoise(vec2(0.8 * u, 1.0), salt);
    float i = floor(u), p = 2.0 * (u - i) - 1.0;
    return (1.0 - p * p) * mix(0.35, 1.0, td_foam_hash(ivec2(int(i), 5), salt));
}

// The line it ends in: the mesh tells the large tongues (SurfMesh.tongues), these are the smaller ones on them, down to a hand's width.
// Another line for every wave (td_surf_drift.y).
float td_surf_line() {
    float u = td_surf1.x + 23.0 * td_surf_drift.y;
    return td_surf_drift.x + 0.40 * (td_surf_tongues(0.62 * u, 121u) - 0.42) + 0.15 * (td_surf_tongues(2.1 * u, 122u) - 0.42)
            + 0.05 * (td_surf_tongues(6.7 * u, 123u) - 0.42) + 0.03 * (td_surf_vnoise(vec2(17.0 * u, 7.0 * td_surf1.y), 124u) - 0.5);
}

/*
    A sandy bed falls off evenly, the game's in steps, whose sides stand in the shade and throw one: a dark band along
    every step. So in shallow water it is drawn from the depth that is told (td_surf_ground), wherever the block behind
    is the ground: what is seen lies on a face of the blocks' grid and not much more than a block over the bed. All that stands
    or swims in the water stays as it is. At a flat view the straight line always lands some blocks too far, over whatever
    ledges are there, unless something stands in the way: then it ends in less than half the way down.
    z: how deep the ground lies here; the first by what is met alone, the second with the flat view.
*/
vec2 td_bed_missed(vec3 look, float raw, float z) {
    float down = max(-look.y, 0.02), far = td_surf_eye + raw;
    vec3 seen = look * far;
    vec3 grid = abs(fract(seen + cameraPositionFract + 0.5) - 0.5);
    float block = max(step(min(grid.x, min(grid.y, grid.z)), 0.004 + 4e-6 * far * far), smoothstep(32.0, 40.0, far));
    float met = block * (1.0 - smoothstep(1.3, 1.8, z - raw * down)), deep = raw * down / max(z, 0.1);
    return vec2(met, max(met, max(smoothstep(1.2, 2.4, deep), smoothstep(2.0, 4.5, z / down) * smoothstep(0.15, 0.45, deep))));
}

// How far out from the viewer the bed is drawn, 1..0: beyond, only the light's way is right (td_water_bent), here and in the
// far water of the mods that draw it. No border of the sheet's or of the loaded land's lies in it at any setting.
float td_bed_near() { return 1.0 - smoothstep(64.0, 100.0, td_surf_eye); }

// The sea's own water where it lies still: the way through it, and its bed (RiverSurface.bed). A river's keeps its own.
float td_sea_layer(float raw, vec3 look) {
    vec2 at = look.xz * td_surf_eye, uv = (cameraPositionFract.xz + at - uRiverBox.xy) / uRiverBox.z;
    float down = -look.y, sea = 1.0 - smoothstep(1.5, 2.5, abs(look.y * td_surf_eye + float(cameraPositionInt.y) + cameraPositionFract.y - (uSeaLevelY - 0.111)));
    if (down <= 0.0 || sea <= 0.0) return raw;
    bool told = uRiverBox.z > 0.0 && clamp(uv, 0.0, 1.0) == uv;
    if (told) sea *= 1.0 - clamp(max(texelFetch(uRiverWakeTex, ivec2(uv * 256.0) + ivec2(512, 1280), 0).z, td_sea_texel(uv).z), 0.0, 1.0);
    if (sea <= 0.0) return raw;
    float way = td_water_bent(raw, down), near = told ? td_bed_near() : 0.0;
    if (near > 0.0) {
        vec4 bed = td_bed_texel(uv);
        float z = bed.x;
        near *= smoothstep(0.03, 0.12, z);
        if (near > 0.0) {
            vec2 missed = td_bed_missed(look, raw, z);
            float shallow = near * sea * (1.0 - smoothstep(5.0, 11.0, z)), even = z / sqrt(1.0 - 0.5625 * (1.0 - down * down));
            even = mix(even, min(even, raw), smoothstep(0.7, 1.5, z - raw * down) * (1.0 - missed.x));   // (something nearer stands in it)
            td_surf_way = even;
            way = 1.0 / mix(1.0 / max(way, 0.01), 1.0 / max(td_water_bent(even, max(even, raw), z), 0.01), near);
            td_surf_missed = shallow * missed.y;
            td_surf_bent = mix(1.0, clamp(z / clamp(raw, 0.1, 8.0), 0.0, 1.0), shallow);
            td_wave_way = mix(td_wave_way, z / max(down, 0.02), shallow);
            td_bed_deep = z;
            td_bed_colour = bed.yzw;
        }
    }
    return sea >= 1.0 ? way : 1.0 / mix(1.0 / max(raw, 0.01), 1.0 / max(way, 0.01), sea);
}

// The way through the water: no longer than the wave is thick there.
void td_surf_layer(inout float layer_dist, vec3 direction_world, bool on_top) {
    td_wave_way = layer_dist;
    if (!td_surf_on()) {
        td_bed_own = 0.0;
        if (on_top && isEyeInWater != 1) layer_dist = td_sea_layer(layer_dist, direction_world);
        return;
    }
    if (td_surf1.w > 0.5) {   // (spray: drops in the air, no water to look into)
        layer_dist = 0.0;
        td_surf_up = direction_world.y;
        return;
    }
    vec3 up = normalize(td_surf_normal);
    td_surf_behind = dot(up, direction_world);
    float n = abs(td_surf_behind), z = td_surf0.z, raw = layer_dist, tilt = 1.0 - abs(up.y);
    if (td_surf_sand()) {   // (a film on the blocks, as clear as it is thin; none before the line it ends in)
        td_surf_front = td_surf_line();
        layer_dist = min(raw, 0.5 * z * (1.0 - exp(-3.0 * max(td_surf_front, 0.0))) / max(n, 0.3));
        return;
    }
    float high = direction_world.y * td_surf_eye + float(cameraPositionInt.y) + cameraPositionFract.y - (uSeaLevelY - 0.111);
    td_surf_hangs = smoothstep(0.4, 0.9, high);
    td_surf_rests = (1.0 - smoothstep(0.35, 0.7, -direction_world.y * raw - z)) * (1.0 - smoothstep(0.3, 0.6, high)) * smoothstep(0.0, 0.05, -direction_world.y);
    // seen through its face, the light has come level through the wave, not up from the ground; and a wave's body is
    // turned over and full of fine air: no clear view through it to what stands behind
    // (coming on slowly from the foot of the face upwards: at the foot the ground is still seen)
    // (and only for who looks into it from its own height: from above the light goes down through it to the ground and back, and
    // a low wave over sand has the sand's colour there)
    float steep = 1.0 - exp(-2.2 * tilt * tilt * (1.0 + tilt)), level = smoothstep(-0.70, -0.25, direction_world.y);
    float body = 7.0 * steep * smoothstep(0.4, 4.0, z) * mix(0.15, 1.0, max(level, smoothstep(2.0, 4.0, z)));
    // (from 24 blocks on nothing comes through)
    float whole = max(min(raw, 24.0), 1.3 * max(z - 0.1, 0.0) * steep + body);
    // (the thin lip shows no clear view of what lies behind it: its surface is rough; thinner than a tenth of a block it is
    // the film on the sand; twelve blocks is as deep as the mesh tells: from there on it is the way down to the ground, as in
    // the open water beside)
    layer_dist = min(whole, max(z + 60.0 * smoothstep(9.0, 11.7, z) + body, 4.0 * smoothstep(0.1, 0.5, tilt) * smoothstep(0.10, 0.14, z)) / max(n, 0.18));
    // (0.12 and thin: the thrown lip, under which there is air; else water down to the ground, running out into the open
    // sea's from 0.17 down)
    float ground = smoothstep(0.0, 0.17, td_surf0.w) * (1.0 - td_surf_lip());
    // (through the lip shows the wave behind it in the shade of the tube, not the ground in the sun or the sky: td_surf_body;
    // from under it, half of what comes through is daylight)
    td_surf_veil = smoothstep(0.0, 0.3, td_surf_lip()) * mix(0.6, 0.92, smoothstep(-0.3, 0.10, up.y));
    // (and who looks level or upwards at a wave's face looks into the wave, not at the sky behind it)
    // (looking up, also where it bends over: at its outline against the sky)
    td_surf_veil = max(td_surf_veil, 0.92 * ground * smoothstep(-0.25, 0.0, direction_world.y) * max(1.0 - smoothstep(0.3, 0.7, up.y), smoothstep(-0.02, 0.03, direction_world.y)));
    td_surf_veil *= smoothstep(-0.08, 0.0, -td_surf_behind);
    layer_dist = max(layer_dist, mix(0.7 * whole, 6.0, smoothstep(1.0, 3.5, whole)) * smoothstep(0.05, 0.11, td_surf0.w));
    // The ground's steps are blocks, but the water's colour over them changes evenly: the way is that of the light bent
    // into the water (index 1.33) down through the smoothed depth, whatever stands far behind on the straight line; through
    // a wave's face it is the way through the wave. In deep water it runs over into the straight way of the sea beside.
    float even = max(z / sqrt(1.0 - 0.5625 * (1.0 - n * n)), mix(0.9, 1.3, level) * max(z - 0.1, 0.0) * steep + body);
    // (towards the sheet's border it is the open sea's, by the same reckoning; not in the lip, whose number lies between)
    float calm = smoothstep(0.85, 0.97, up.y) * (1.0 - td_surf_lip()), sea = 1.0 - smoothstep(0.0, mix(0.10, 0.17, calm), td_surf0.w), near = td_bed_near();
    float shallow = isEyeInWater == 1 ? 0.0 : max(ground, calm) * near * smoothstep(0.03, 0.12, z) * (1.0 - smoothstep(5.0, 11.0, z));
    // (no bed on the roof of a tube, behind which there is no ground)
    float bed = shallow * smoothstep(-0.1, 0.3, up.y) * smoothstep(0.0, 0.1, -td_surf_behind);
    vec2 missed = td_bed_missed(direction_world, raw, z);
    even = mix(even, min(even, raw), smoothstep(0.7, 1.5, z - raw * n) * (1.0 - steep) * (1.0 - bed * missed.x));   // (something nearer stands in it)
    td_wave_way = mix(mix(layer_dist, mix(even, max(even, raw), smoothstep(5.0, 11.7, z)), ground), raw, 1.0 - smoothstep(0.0, 0.10, td_surf0.w));
    if (isEyeInWater == 1) {
        layer_dist = td_wave_way;
        return;
    }
    td_wave_way = mix(td_wave_way, z / max(n, 0.02), calm * (1.0 - smoothstep(5.0, 11.0, z)));
    even = mix(even, max(even, td_water_bent(raw, n)), (1.0 - near) * calm);
    layer_dist = mix(layer_dist, td_water_bent(even, max(even, raw), z), max(ground, calm));
    td_surf_missed = bed * missed.y;
    td_surf_way = even;
    td_surf_bent = mix(1.0, clamp(z / clamp(raw, 0.1, 8.0), 0.0, 1.0), shallow);
    td_bed_deep = z;
    td_bed_colour = td_surf_bed;
    if (sea <= 0.0) return;
    vec4 own = vec4(td_surf_missed, td_surf_way, td_surf_bent, z);
    td_surf_missed = 0.0;
    td_surf_bent = 1.0;
    td_bed_own = 1.0 - sea;
    float told = td_wave_way;
    layer_dist = 1.0 / mix(1.0 / max(layer_dist, 0.01), 1.0 / max(td_sea_layer(raw, direction_world), 0.01), sea);
    own = mix(own, vec4(td_surf_missed, td_surf_way, td_surf_bent, td_bed_deep), sea);
    td_wave_way = told;
    td_surf_missed = own.x;
    td_surf_way = own.y;
    td_surf_bent = own.z;
    td_bed_deep = own.w;
    td_bed_colour = mix(td_surf_bed, td_bed_colour, sea);
}

// The distance to the edge of the wet sand (blocks, inside positive): small tongues between the paths that tell it.
float td_surf_edge() {
    vec2 q = td_surf1.xy;
    return -8.0 * (td_surf1.w + 1.0) - 4.0 + 0.55 * (td_surf_vnoise(vec2(q.x * 0.8, 3.0), 85u) - 0.5)
            + 0.30 * (td_surf_vnoise(q * vec2(2.3, 1.1), 86u) - 0.5) + 0.12 * (td_surf_vnoise(q * vec2(7.0, 5.0), 87u) - 0.5);
}

// Wet sand sends back about half the light dry sand does (Lekner and Dorf 1988: what is scattered in the film is turned
// back into the ground): under the film the waves leave on it, and under water. The share of its light it loses.
float td_surf_wet(float layer_dist) {
    if (td_surf1.w > 0.5) return 0.0;
    float wet = mix(0.60, TD_WATER_WET, smoothstep(0.1, 1.0, layer_dist));
    // (it dries from its edge inwards, in patches)
    return td_surf_sand() ? wet * smoothstep(0.0, 1.0, td_surf_edge() + 0.6 * td_surf_vnoise(td_surf1.xy * 0.9, 129u) - 0.2) : wet;
}

// Where waves break on a beach the last of the water is full of sand: how much it hides the ground (0..1).
float td_surf_turbid() {
    if (!td_surf_on() || td_surf_sand() || td_surf1.w > 0.5) return 0.0;
    // (not where the water stands up in a wave: that is drawn from the clear water in front of it)
    // (thick where a wave has just stirred it up, in clouds that drift and tear; between them the ground shows)
    vec2 q = td_surf1.xy;
    float cloud = 0.6 * td_surf_vnoise(q * vec2(0.30, 0.17), 66u) + 0.4 * td_surf_vnoise(q * vec2(0.83, 0.47) + 3.0, 67u);
    return (0.08 + 0.72 * smoothstep(0.35, 0.95, td_surf0.y * (0.55 + 0.9 * cloud))) * (1.0 - smoothstep(0.30, 1.35, td_surf0.z)) * smoothstep(0.12, 0.34, td_surf0.y) * smoothstep(0.125, 0.17, td_surf0.w)
            * smoothstep(0.82, 0.96, abs(normalize(td_surf_normal).y));
}
// (its colour: the ground's; over dark ground, where it is deep enough, that of the bubbles in it)
vec3 td_surf_mud() { return max(td_surf_bed, 0.45 * smoothstep(0.15, 1.1, td_surf0.z) * TD_AERATED); }

float td_surf_comb = 0.0;   // the streaks at this pixel, -1..1
vec3 td_surf_wave = vec3(0.0, 1.0, 0.0);   // the water's normal at this pixel, its waves and ripples
vec3 td_surf_focus = vec3(0.0);              // what the caustics add to the sun's light that comes back from the ground

// Photon shows its own sand under water brighter than the light that is left of the sun's half would make it here: by this much,
// measured in the game on one stretch of sea with the surf and without it. Sand only, told by its yellow, not the dark beds.
const float TD_SAND_BED = 1.9;
float td_bed_pale(vec3 bed) {
    return mix(1.0, TD_SAND_BED, (1.0 - smoothstep(1.12, 1.30, bed.r / max(bed.g, 1e-4))) * (1.0 - smoothstep(0.75, 0.84, bed.b / max(bed.g, 1e-4))));
}

/*
    The ground as it is seen through td_surf_way blocks of water, in light that came down through the water (the sun's share
    of it: Photon tints that alone). Seen where the line of sight, bent by the waves at this pixel, comes down on it: so its
    grain and its ripple marks sway with them. The grain is that of the game's blocks, sixteen pixels wide; the marks run along
    the waves' crests, a hand to a step apart, here clear, there washed out.
*/
vec3 td_surf_ground() {
    vec3 a = td_water_absorption(), v = normalize(td_wave_scene), n = td_surf_wave.y < 0.0 ? -td_surf_wave : td_surf_wave;
    float z = td_bed_deep;
    vec3 way = refract(v, n, 0.75);
    vec2 to = way.xz * min(z / max(-way.y, 0.05), 4.0 * z), at = td_wave_scene.xz + to;
    vec2 ax = dFdx(td_wave_scene.xz), ay = dFdy(td_wave_scene.xz), bx = dFdx(td_surf1.xy), by = dFdy(td_surf1.xy);
    float grain = 0.0, fine = 1.0 - smoothstep(0.03, 0.10, td_wave_footprint);
    if (fine > 0.0) {
        vec2 p = (at + cameraPositionFract.xz) * 16.0;
        grain = fine * (td_foam_hash(cameraPositionInt.xz * 16 + ivec2(floor(p)), 121u) - 0.5);
    }
    float marks = 0.0, seen = td_bed_own * (1.0 - smoothstep(0.05, 0.12, td_wave_footprint)) * smoothstep(0.25, 0.7, z);
    if (seen > 0.0) {
        // (their place in the sheet's coordinates: how those change across the picture)
        float det = ax.x * ay.y - ax.y * ay.x;
        vec2 o = to + td_surf_drift, s = abs(det) > 1e-10 ? vec2(ay.y * o.x - ay.x * o.y, ax.x * o.y - ax.y * o.x) / det : vec2(0.0);
        vec2 q = td_surf1.xy + bx * s.x + by * s.y;
        float bend = 2.2 * td_surf_vnoise(q * vec2(0.35, 0.5), 122u) + 0.7 * td_surf_vnoise(q * vec2(1.3, 1.1), 123u);
        float wave = fract(q.y * 2.6 + bend);
        marks = seen * (smoothstep(0.0, 0.62, wave) - smoothstep(0.62, 1.0, wave) - 0.5) * smoothstep(0.35, 0.75, td_surf_vnoise(q * vec2(0.11, 0.23), 124u));
    }
    vec3 bed = td_bed_colour * td_bed_pale(td_bed_colour) * (1.0 + 0.16 * grain + 0.14 * marks) * exp(-a * td_surf_way), down = exp(-a * 1.2 * z);
#if defined TD_PHOTON_CAUSTICS_INCLUDED && defined WATER_CAUSTICS
    if (td_surf_eye < 48.0 && z < 6.0) {
        // (a wave stands higher than the sea's level, by which the sea is told from a lake)
        float light = td_caustics(vec3(at.x, uSeaLevelY - 0.111 - float(cameraPositionInt.y) - cameraPositionFract.y - z, at.y), z, light_dir);
        td_surf_focus = bed * down * (light - 1.0) * (1.0 - smoothstep(36.0, 48.0, td_surf_eye)) * (1.0 - smoothstep(3.5, 6.0, z));
    }
#endif
    return bed * mix(vec3(1.0), down, 0.7);
}

// The water behind the lip as it sends back the light: the ground's colour through some blocks of it.
vec3 td_surf_body() {
    // (the thinner it is, the more of the light behind comes through; its streaks are thicker and thinner water)
    // (in a wave's face the light goes down to the ground and comes back, some three times the water's height: a small wave over
    // pale sand has the sand's colour, a large one is turquoise)
    float z = min(td_surf0.z, 2.0), way = mix(3.2 * min(td_surf0.z, 2.5), mix(2.6, 4.0, smoothstep(0.1, 0.9, z)) + 2.0 * z, smoothstep(0.0, 0.3, td_surf_lip()));
    return (0.7 + 0.3 * td_surf_comb) * max(td_surf_bed, 0.3 * TD_AERATED) * exp(-td_water_absorption() * way);
}

/*
    The short waves on the mesh are few, their long ones being the mesh's own shape: alone they would line up like a
    weave. The water they run on is never still: it pushes them out of line here and there (added to their place), and
    small eddies and older ripples cross them (td_surf_ripples: slopes, with the root mean square they are asked for).
*/
vec2 td_surf_warp(vec2 scene_xz) {
    vec2 large = vec2(td_foam_patches(scene_xz, 1, 101u), td_foam_patches(scene_xz, 1, 102u)) - 0.5;
    vec2 small = vec2(td_foam_noise(scene_xz, 1, 103u).x, td_foam_noise(scene_xz, 1, 104u).x) - 0.5;
    return 1.3 * large + 0.45 * small;
}

float td_surf_near = 0.0;    // how far the finest ripples are drawn at this pixel: close by the sun glints on each of them, not on a haze of them

vec2 td_surf_ripples(vec2 scene_xz, float rms, float footprint) {
    float t = TD_SURF_CLOCK;
    vec2 g = vec2(0.0), warp = 0.35 * (td_surf_warp(scene_xz + 3.7));
    for (int o = 0; o < 5; o++) {
        int k = o == 0 ? 2 : o == 1 ? 5 : o == 2 ? 11 : o == 3 ? 24 : 53;
        float seen = 1.0 - smoothstep(0.20, 0.45, footprint * float(k));
        if (seen <= 0.0) break;
        if (o > 2) td_surf_near += 0.45 * seen;
        // (each finer set turned against the one before, two of each that run through each other)
        vec2 run = (o == 0 ? vec2(0.50, 0.36) : o == 1 ? vec2(-0.22, 0.41) : o == 2 ? vec2(0.31, -0.17) : o == 3 ? vec2(-0.24, -0.21) : vec2(0.19, 0.27)) * mod(t, 1000.0);
        vec2 a = td_foam_noise(scene_xz + warp - run, k, 105u + uint(o)).yz, b = td_foam_noise(scene_xz - warp + run.yx + 0.5, k, 109u + uint(o)).yz;
        g += seen * (a + b) * (o == 0 ? 0.38 : o == 1 ? 0.18 : o == 2 ? 0.085 : o == 3 ? 0.042 : 0.019);
    }
    return g * rms;
}

float td_surf_rest = 0.0;   // mean square slope of those too fine for the pixels: they spread the sun's light on the face

// The water a standing wave draws up its face is combed into streaks that run up and down it; n0: the mesh's normal.
vec3 td_surf_streaks(vec3 n, vec3 n0, float footprint) {
    // (they run on over the lip that is drawn out of it)
    float lip = smoothstep(0.0, 0.3, td_surf_lip()), steep = max(smoothstep(0.12, 0.6, 1.0 - n0.y), 0.85 * lip) * (1.0 - smoothstep(0.3, 0.8, td_surf0.x));
    if (steep <= 0.0) return n;
    vec2 q = td_surf1.xy, wide = vec2(td_surf_vnoise(q * vec2(0.31, 0.45), 91u), td_surf_vnoise(q * vec2(0.9, 0.7), 87u)) - 0.5;
    // (no two the same distance apart, wandering as they go up; much of them here, little there)
    q.x += 2.4 * wide.x + 0.8 * wide.y;
    float slope = 0.0, k = 2.1, comb = 0.0, amp = 0.42, up = 0.16;
    for (int o = 0; o < 5; o++) {
        float seen = 1.0 - smoothstep(0.25, 0.6, footprint * k);
        td_surf_rest += (1.0 - seen) * 0.0008;
        if (seen <= 0.0) { k *= 2.1; continue; }
        vec2 s = q * vec2(k, up * k);
        float much = 0.35 + 1.3 * td_surf_vnoise(q * vec2(0.8, 0.55) * (1.0 + 0.7 * float(o)), 84u + uint(o));
        slope += seen * much * (td_surf_vnoise(s + vec2(0.12, 0.0), 92u + uint(o)) - td_surf_vnoise(s - vec2(0.12, 0.0), 92u + uint(o)));
        comb += amp * seen * (2.0 * td_surf_vnoise(s, 92u + uint(o)) - 1.0);
        amp *= 0.72;
        k *= 2.1;
        up *= 1.25;
    }
    td_surf_comb = clamp(comb, -1.0, 1.0) * steep;
    vec3 along = normalize(vec3(-n0.z, 0.0, n0.x) + vec3(1e-5, 0.0, 0.0));
    // (a face is smooth as glass: the streaks are slight; small ripples run over it and break the sun's light on it up)
    vec3 climb = cross(along, n0);
    vec2 r = vec2(0.0);
    for (int o = 0; o < 2; o++) {
        float c = o == 0 ? 3.1 : 7.7, seen = 1.0 - smoothstep(0.25, 0.6, footprint * c);
        vec2 a = td_surf1.xy * c + 2.0 * wide + vec2(0.0, (o == 0 ? 0.9 : -1.4) * mod(TD_SURF_CLOCK, 1000.0));
        float m = td_surf_vnoise(a, 81u + uint(o));
        td_surf_rest += (1.0 - seen) * 0.0014;
        r += seen * (o == 0 ? 1.0 : 0.6) * vec2(td_surf_vnoise(a + vec2(0.2, 0.0), 81u + uint(o)) - m, td_surf_vnoise(a + vec2(0.0, 0.2), 81u + uint(o)) - m);
    }
    td_surf_rest *= steep * steep;
    return normalize(n + (along * (slope * mix(0.14, 0.34, lip) + 0.22 * r.x) + climb * 0.22 * r.y) * steep);
}

// Heaped round puffs that grow into each other (x, about 0..1) and the slope of them (yz).
vec3 td_surf_lumps(vec2 q, uint salt) {
    // (four cells are enough: a lump's top lies in the middle six tenths of its cell, and at 0.7 cell from it the lump has ended)
    vec2 i = floor(q - 0.5), f = q - i, to = vec2(0.0);
    ivec2 c = ivec2(i);
    float sum = 0.0;
    for (int n = 0; n < 4; n++) {
        ivec2 o = ivec2(n & 1, n >> 1);
        vec2 r = f - vec2(o) - 0.2 - 0.6 * td_foam_hash2(c + o, salt);
        float w = max(exp(-9.0 * dot(r, r)) - 0.01216, 0.0);
        sum += w;
        to += w * r;
    }
    sum = max(sum, 1e-3);
    return vec3(clamp(1.0 + log(sum) / 9.0, 0.0, 1.0), -2.0 * to / sum);
}

// The froth at q of the sheet's own coordinates: x its lumps, y its grain (0..1 each), zw the slope. Broad soft billows,
// on them clots a hand wide and less, on those the bubbles.
vec4 td_surf_froth(vec2 q, float footprint, uint salt) {
    vec2 bend = vec2(td_surf_vnoise(q * 0.9, salt + 20u), td_surf_vnoise(q * 0.9 + 5.0, salt + 20u)) - 0.5;
    vec2 w = q * 1.5 + 1.2 * bend;
    float b0 = td_surf_vnoise(w, salt + 21u), bx = td_surf_vnoise(w + vec2(0.35, 0.0), salt + 21u), by = td_surf_vnoise(w + vec2(0.0, 0.35), salt + 21u);
    vec3 heap = td_surf_lumps(q * 2.3 + 1.1 * bend, salt + 23u);
    float lump = 0.28 * b0 + 0.23 * heap.x, grain = 0.0, k = 5.5, amp = 0.24;
    vec2 slope = vec2(b0 - bx, b0 - by) * 0.40 + heap.yz * 0.11;
    q += 0.35 * bend;
    for (int o = 0; o < 3; o++) {
        // (no octave finer than the pixels can show)
        float seen = 1.0 - smoothstep(0.25, 0.70, footprint * k);
        vec3 h = seen > 0.0 ? td_surf_lumps(q * k + 0.9 * td_surf_vnoise(q * k * 0.6, salt + 9u + uint(o)), salt + uint(o)) : vec3(0.74, 0.0, 0.0);
        lump += amp * mix(0.74, h.x, seen);
        slope += h.yz * seen * 0.075;
        q = mat2(0.8, 0.6, -0.6, 0.8) * q + 3.7;
        slope = mat2(0.8, 0.6, -0.6, 0.8) * slope;
        float sg = 1.0 - smoothstep(0.25, 0.70, footprint * 2.5 * k);
        grain += 0.3334 * mix(0.5, td_surf_vnoise(q * 2.5 * k, salt + 6u + uint(o)), sg);
        k *= 2.3;
        amp *= 0.8;
    }
    // (the same mean and spread whatever the octaves)
    return vec4(0.74 + 1.1 * (lump - 0.658), grain, slope);
}

// Distance from the edges of a cellular pattern (0 on an edge) at q.
float td_surf_net(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    ivec2 c = ivec2(i);
    float f1 = 8.0, f2 = 8.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            ivec2 o = ivec2(x, y);
            vec2 r = vec2(o) + td_foam_hash2(c + o, salt) - f;
            float d = dot(r, r);
            if (d < f1) { f2 = f1; f1 = d; } else if (d < f2) f2 = d;
        }
    }
    return sqrt(f2) - sqrt(f1);
}

// Old foam: its holes have grown into an open lace of threads, large holes beside small ones, the threads full of holes
// themselves and torn. On a wave's face the water that is drawn up it combs them into streaks; on the sand the water
// running back does.
float td_surf_old(vec2 scene_xz, float density, float footprint) {
    vec2 q = td_surf1.xy;
    vec2 warp = vec2(td_surf_vnoise(q * 1.1, 88u), td_surf_vnoise(q * 1.1 + 7.0, 88u)) + 0.45 * vec2(td_surf_vnoise(q * 3.7, 89u), td_surf_vnoise(q * 3.7 + 9.0, 89u));
    float fine = td_surf_vnoise(q * 9.0, 94u), near = 1.0 - smoothstep(0.03, 0.15, footprint);
    float comb = td_surf_sand() ? 1.0 : smoothstep(0.10, 0.40, 1.0 - abs(normalize(td_surf_normal).y)), face = comb;
    // (in the last of the water the backwash draws it out into streaks towards the sea, here more, there less)
    if (!td_surf_sand()) comb = max(comb, (1.0 - smoothstep(0.7, 1.9, td_surf0.z)) * smoothstep(0.30, 0.62, td_surf_vnoise(q * vec2(0.19, 0.11), 65u)));
    float lie = 1.0, run = 1.0;
    if (comb < 1.0) {
        float e1 = td_foam_cells(scene_xz, 1.1 * warp, 1.0, 93u), e2 = td_foam_cells(scene_xz, 2.6 * warp, 3.0, 97u);
        lie = min(e1 + 0.36 * (e2 - 0.22), 0.45 * e1 + 0.80 * e2 + 0.03) + 0.16 * (fine - 0.5);
        if (near > 0.0) lie += near * 0.30 * smoothstep(0.22, 0.60, td_foam_cells(scene_xz, 4.0 * warp, 7.0, 98u));
    }
    if (comb > 0.0) {
        // (narrower on a face, where the streaks run from the trough to the crest)
        vec2 s = td_surf_sand() ? vec2(1.7, 1.1) : vec2(2.5, 0.85);
        run = min(td_surf_net(q * s + 0.8 * warp, 90u), 0.05 + 0.6 * td_surf_net(q * s * vec2(2.4, 2.1) + 1.3 * warp, 91u));
        if (near > 0.0) run = mix(run, min(run + 0.10, 0.06 + 0.7 * td_surf_net(q * s * vec2(6.0, 3.6) + 1.9 * warp, 99u)), 0.7 * near);
        run += (td_surf_sand() ? 0.12 : 0.30) * (td_surf_vnoise(q * (td_surf_sand() ? vec2(8.0, 0.8) : vec2(7.0, 1.9)) + 1.5 * warp, 92u) - 0.5) + 0.12 * (fine - 0.5);
    }
    float e = mix(lie, run, comb);
    // (close to the eye: the bubbles that fray its edges)
    if (footprint < 0.02) e += (1.0 - smoothstep(0.006, 0.02, footprint)) * (0.13 * (td_surf_vnoise(q * 23.0 + 2.0 * warp, 82u) - 0.5) + 0.09 * (td_surf_vnoise(q * 61.0, 70u) - 0.5));
    // much of it here, none there
    float d = density * (0.15 + 1.7 * smoothstep(0.15, 0.85, 0.6 * td_foam_patches(scene_xz, 1, 95u) + 0.4 * td_surf_vnoise(q * 0.35, 96u)));
    if (td_surf_sand()) d *= 0.15 + 1.1 * smoothstep(0.2, 0.8, td_surf_vnoise(q * vec2(0.23, 0.13), 96u));
    // (the streaks go up a face in bundles, no two as wide or as far apart)
    else if (face > 0.0) d *= mix(1.0, 0.25 + 0.95 * smoothstep(0.30, 0.75, td_surf_vnoise(vec2(q.x * 0.85 + 1.4 * warp.x, q.y * 0.21), 69u)), face);
    // (the lip is drawn out of the clear water of the face; its thin edge frays)
    else d *= mix(1.0, 0.75, comb) * (1.0 - 0.8 * td_surf_lip() * smoothstep(0.3, 0.8, td_surf0.z));
    d = clamp(d, 0.0, 0.95);
    float t = 0.27 * pow(-log(1.0 - 0.97 * d), 0.74), soft = 0.035 + footprint * 0.5;
    // (thin foam lets the water through, the thickest threads do not; on sand what little lies there is a veil, what comes over
    // the shore line as white as before it)
    return (td_surf_sand() ? mix(0.60, 0.85, smoothstep(0.15, 0.45, density)) : 0.85) * smoothstep(0.0, 0.05, d) * (1.0 - smoothstep(t - soft, t + soft, e)) * mix(0.55, 1.0, smoothstep(0.0, 0.10, t - e));
}

// Thick foam lies in heaps one to two steps wide and as high as a hand or two (blocks).
vec3 td_surf_heaps(vec2 q, uint salt) {
    q += 0.7 * vec2(td_surf_vnoise(q * 0.7, salt + 1u), td_surf_vnoise(q * 0.7 + 5.0, salt + 1u));
    return vec3(0.26, 0.161, 0.161) * td_surf_lumps(q * 0.62, salt + 2u) + vec3(0.15, 0.218, 0.218) * td_surf_lumps(q * 1.45 + 3.0, salt + 3u);
}

// Their light: x how much of it they get (they stand in each other's sun, and little reaches the hollows between them), yz their
// slope. sun: a block towards the sun in q's coordinates, up: how much its light rises on the way.
vec3 td_surf_heaped(vec2 q, vec2 sun, float up, uint salt) {
    vec3 heap = td_surf_heaps(q, salt);
    float h = heap.x, shade = 0.0;
    for (int i = 1; i < 3; i++) {
        float d = 0.22 * float(i * i);
        shade = max(shade, td_surf_heaps(q + sun * d, salt).x - h - d * up);
    }
    return vec3((1.0 - 0.45 * smoothstep(0.0, 0.10, shade)) * mix(0.70, 1.05, smoothstep(0.16, 0.36, h)), 0.15 * heap.yz);
}

// Rolling froth is a heap of round clods, a step wide and smaller, that swell out of each other: x how deep a place lies in
// the hollows between them (0..1; dark whichever way the sun stands, no light gets down there), y where the hollows are open
// down to the water, zw the clods' slope.
vec4 td_surf_clods(vec2 q, float footprint, uint salt) {
    vec2 w = vec2(td_surf_vnoise(q * 1.3, salt), td_surf_vnoise(q * 1.3 + 5.0, salt)) - 0.5;
    float much = td_surf_vnoise(q * 0.7 + 1.5 * w, salt + 1u), fine = 1.0 - smoothstep(0.06, 0.13, footprint);
    vec3 a = td_surf_lumps(q * vec2(1.75, 2.05) + 1.0 * w, salt + 2u), b = vec3(0.8, 0.0, 0.0);
    if (fine > 0.0) b = td_surf_lumps(q * vec2(4.3, 4.9) + 2.0 * w + 0.6 * a.yz, salt + 3u);
    // (here heaped up high, there nearly smooth)
    // (a hollow is no crease that runs on and on: broken up every hand or two)
    float da = (1.0 - smoothstep(0.60, 0.88, a.x)) * (0.40 + 0.80 * much) * smoothstep(0.25, 0.60, td_surf_vnoise(q * 3.1 + 2.0 * w, salt + 4u)), db = mix(0.18, (1.0 - smoothstep(0.58, 0.86, b.x)) * (0.35 + 0.75 * much), fine);
    float deep = 1.0 - (1.0 - min(da, 1.0)) * (1.0 - 0.7 * db);
    // close by the clots a finger or two wide of which all froth is made, each in the shade of the next
    float close = 1.0 - smoothstep(0.018, 0.055, footprint);
    if (close > 0.0) {
        float g = 0.58 * td_surf_vnoise(q * vec2(10.0, 11.5) + 3.0 * w + 0.8 * b.yz, salt + 5u) + 0.42 * td_surf_vnoise(q * vec2(24.0, 27.0) + 5.0 * w, salt + 6u);
        deep = 1.0 - (1.0 - deep) * (1.0 - close * (0.45 + 0.35 * much) * (1.0 - smoothstep(0.26, 0.60, g)));
    }
    return vec4(deep, smoothstep(0.55, 0.90, da) * smoothstep(0.25, 0.60, db) * smoothstep(0.50, 0.75, much), (a.yz * 0.55 + b.yz * fine * 0.45) * (0.5 + 0.5 * much));
}

/*
    The surf's foam at a pixel: the net the waves leave behind them, and the roller's thick white water: froth heaped on
    froth down to the hand's size, with green water between the clots where it is thinner. The net lies still in the
    world, the froth goes with the wave: two patterns, carried along for 0.6 s each and faded out before they are put
    back, take turns.
*/
// Froth stands up in lumps a foot or two wide, and whoever looks along it sees their tops and not what lies between them:
// laid on flat, its pattern would shrink to hairs there. What is seen at q along a line of sight that comes down towards the
// eye's foot by look for each block of height: the place, and how high it stands (0..1).
vec3 td_surf_stand(vec2 q, vec2 look, uint salt) {
    const float TALL = 0.16;
    look *= TALL;
    if (dot(look, look) < 0.003) return vec3(q, td_surf_vnoise(q * 2.3, salt));
    vec2 at = q + 0.5 * look;
    float h = td_surf_vnoise(at * 2.3, salt), z = 1.0;
    for (int i = 0; i < 3; i++) {
        float z1 = z - 0.3333;
        vec2 to = q + look * (z1 - 0.5);
        float h1 = td_surf_vnoise(to * 2.3, salt);
        if (h1 >= z1) {
            float above = max(z - h, 0.0), part = above / max(above + h1 - z1, 1e-4);
            return vec3(mix(at, to, part), mix(h, h1, part));
        }
        at = to;
        h = h1;
        z = z1;
    }
    return vec3(at, h);
}
float td_surf_foam(vec2 scene_xz, float footprint, out vec2 relief, out float light) {
    float fresh = td_surf_sand() ? smoothstep(0.35, 0.85, td_surf0.x) : smoothstep(0.30, 0.85, td_surf0.y), foam = 0.0;
    relief = vec2(0.0);
    light = 0.97;
    // (foam goes with the water it lies on: back towards the wave that comes, up with it and on)
    if (!td_surf_sand()) scene_xz -= td_surf_drift;
    if (fresh > 0.0) foam = td_foam(scene_xz, td_surf0.x, footprint, relief, light);
    if (fresh < 1.0 && td_surf0.x > 0.01) {
        foam = mix(td_surf_old(scene_xz, td_surf0.x, footprint), foam, fresh);
        relief *= fresh;
        // (a cushion of bubbles, no paper)
        float seen = 1.0 - smoothstep(0.008, 0.05, footprint);
        if (seen > 0.0) {
            vec2 b = td_surf1.xy * 17.0 + 2.0 * td_surf_vnoise(td_surf1.xy * 5.0, 82u);
            float m = 0.6 * td_surf_vnoise(b, 85u) + 0.4 * td_surf_vnoise(b * 2.9, 86u);
            relief += seen * (1.0 - fresh) * foam * 0.5 * vec2(td_surf_vnoise(b + vec2(0.3, 0.0), 85u) - m, td_surf_vnoise(b + vec2(0.0, 0.3), 85u) - m);
            light *= 1.0 + seen * (1.0 - fresh) * 0.42 * (m - 0.55);
        }
    }
    // (the lower edge of the white that comes down a front frays into threads and tongues that run ahead of it)
    // (what falls over a river's step has no clods, SurfMesh.falls: known by its air and its thickness, which are the same all over)
    bool falls = abs(td_surf0.y - 0.6) < 0.004 && abs(td_surf0.z - 1.4) < 0.01 && dot(td_surf_drift, td_surf_drift) < 1e-6;
    float edge = td_surf0.x, runs = falls ? 0.0 : smoothstep(0.26, 0.32, td_surf0.w);
    if (edge > 0.05 && edge < 0.98 && td_surf0.w > 0.25) {
        vec2 q = td_surf1.xy;
        float bend = td_surf_vnoise(q * vec2(0.9, 0.7), 112u);
        edge += runs * 3.2 * edge * (1.0 - edge) * (0.62 * td_surf_vnoise(vec2(q.x * 3.1 + 1.6 * bend, q.y * 0.7), 113u) + 0.38 * td_surf_vnoise(vec2(q.x * 8.3 + 2.5 * bend, q.y * 1.3), 114u) - 0.5);
    }
    float roll = smoothstep(0.66, 0.95, edge);
    // (which way the sun lies on the sheet: from how its place and its coordinates change across the picture)
    vec2 ax = dFdx(td_wave_scene.xz), ay = dFdy(td_wave_scene.xz), bx = dFdx(td_surf1.xy), by = dFdy(td_surf1.xy);
    if (roll > 0.0) {
        vec2 q = td_surf1.xy + 0.35 * vec2(td_surf_vnoise(td_surf1.xy * 1.3, 83u), td_surf_vnoise(td_surf1.xy * 1.3 + 9.0, 84u));
        float speed = 8.0 * clamp((td_surf0.w - 0.25) * (1.0 / 0.24), 0.0, 1.0);
        vec4 f;
        vec3 heap;
        vec4 clod = vec4(0.0);
        float det = ax.x * ay.y - ax.y * ay.x, flat_ = max(length(light_dir.xz), 0.05), up = light_dir.y / flat_;
        vec2 to = light_dir.xz / flat_, s = abs(det) > 1e-10 ? vec2(ay.y * to.x - ay.x * to.y, ax.x * to.y - ax.y * to.x) / det : vec2(0.0);
        vec2 sun = bx * s.x + by * s.y;
        sun *= min(1.0, 1.5 / max(length(sun), 1e-3));
        // (how large a pixel is on the froth itself: on a front at the height of the eye it is small, though a level sea there
        // would be seen from the side)
        float wide = max(length(bx), length(by));
        footprint = clamp(sqrt(abs(bx.x * by.y - bx.y * by.x)), 0.35 * wide, wide);
        // (the line of sight on the froth: how far it runs along it while it comes down by a block)
        vec3 px = dFdx(td_wave_scene), py = dFdy(td_wave_scene), to_eye = -normalize(td_wave_scene);
        float xx = dot(px, px), xy = dot(px, py), yy = dot(py, py), ex = dot(to_eye, px), ey = dot(to_eye, py), full = max(xx * yy - xy * xy, 1e-12);
        vec2 on = vec2(ex * yy - ey * xy, ey * xx - ex * xy) / full, look = (bx * on.x + by * on.y) / sqrt(max(1.0 - on.x * ex - on.y * ey, 0.01));
        // (a clod that covers less than two pixels is not worth its price: there the froth is as light as its clods make it, and flat)
        float clods = falls ? 0.0 : 1.0 - smoothstep(0.17, 0.27, footprint), tall = 0.0;
        look *= clods * min(1.0, 4.0 / max(length(look), 1e-3));
        // (two patterns by turns while it moves, one that lies still when it does not)
        float c = TD_SURF_CLOCK * (1.0 / 0.6), w = 1.0 - abs(2.0 * fract(c) - 1.0);
        bool rolling = speed >= 0.2;
        f = clod = vec4(0.0);
        heap = vec3(0.0);
        for (int i = 0; i < (rolling ? 2 : 1); i++) {
            float at = c + 0.5 * float(i), share = !rolling ? 1.0 : i == 0 ? w : 1.0 - w;
            uint n = rolling ? 32u * uint(int(floor(at)) & 63) + 16u * uint(i) : 0u;
            if (rolling && share < 0.04) continue;
            vec2 p = rolling ? q - vec2(0.0, speed * 0.6 * (fract(at) - 0.5)) : q;
            if (clods > 0.0) {
                vec3 stand = td_surf_stand(p, look, 160u + n);
                p = stand.xy;
                tall += share * (stand.z - 0.5) * clods;
            }
            f += share * td_surf_froth(p, footprint, 100u + n);
            // (what tumbles is heaped up smaller than what lies)
            float small = rolling && !falls ? 1.0 + 0.9 * smoothstep(0.5, 3.0, speed) : 1.0;
            heap += share * td_surf_heaped(p * small, sun * small, up * small, 140u + n);
            // (0.25: how dark the hollows make it on the whole)
            if (rolling) clod += smoothstep(0.2, 0.8, share) * (clods > 0.0 ? mix(vec4(0.25, 0.0, 0.0, 0.0), td_surf_clods(p, footprint, 3000u + n), clods) : vec4(0.25, 0.0, 0.0, 0.0));
        }
        // (the mean of two patterns is flatter than either)
        if (rolling) {
            float more = 1.0 / sqrt(w * w + (1.0 - w) * (1.0 - w));
            f = (f - vec4(0.74, 0.5, 0.0, 0.0)) * more + vec4(0.74, 0.5, 0.0, 0.0);
            tall *= more;
        }
        // (a heap of lumps: their tops stand in the light, little of it gets down between them)
        float top = f.x - 0.74;
        // (deeper while it tumbles than when it lies)
        float rolls = falls ? 0.0 : smoothstep(0.5, 3.0, speed);
        light = mix(light, clamp(mix(0.94, 0.90, rolls) + (top > 0.0 ? 0.70 : mix(1.55, 2.6, rolls)) * top + mix(0.58, 0.80, rolls) * (f.y - 0.5), 0.30, 1.12) * pow(heap.x, 1.0 + 0.8 * rolls) * (1.0 - 0.66 * rolls * clod.x) * (0.98 + 0.36 * clamp(tall, -0.5, 0.5)), roll);
        relief = mix(relief, -mix(2.4, 3.2, rolls) * f.zw - mix(5.0, 6.5, rolls) * heap.yz - 0.9 * rolls * clod.zw, roll);
        float thin = 1.0 - smoothstep(0.78, 1.0, td_surf0.x);
        foam = mix(foam, (1.0 - 0.8 * smoothstep(0.02, -0.12, f.y + 0.35 * (f.x - 0.74) - mix(0.30, 0.46, thin))) * (1.0 - 0.7 * rolls * clod.y), roll);
        // (within arm's reach lying froth is bubbles, from a thumb down to a few millimetres: large ones here, small ones there.
        // What tumbles goes by too fast for its bubbles to be seen)
        float bubbles = falls ? 0.0 : (1.0 - smoothstep(0.0025, 0.009, footprint)) * roll * (1.0 - rolls);
        if (bubbles > 0.0) {
            vec2 r = q * 46.0 + 5.0 * vec2(td_surf_vnoise(q * 7.0, 93u), td_surf_vnoise(q * 7.0 + 5.0, 93u)) + f.zw;
            float big = smoothstep(0.50, 0.85, td_surf_vnoise(q * 11.0, 94u));
            vec3 b1 = td_surf_lumps(r, 91u), b2 = td_surf_lumps(r * 2.4 + b1.yz, 92u);
            light *= 1.0 - bubbles * (0.40 * big * (1.0 - smoothstep(0.50, 0.86, b1.x)) + 0.16 * (1.0 - smoothstep(0.50, 0.86, b2.x)));
            relief -= bubbles * (0.6 * big * b1.yz + 0.25 * b2.yz);
            foam *= 1.0 - bubbles * big * 0.6 * smoothstep(0.74, 0.60, b1.x + 0.35 * (f.y - 0.5));
        }
        // (before the very eye the froth is no wall: it opens to the water in it)
        float near = isEyeInWater == 1 || falls ? 0.0 : 1.0 - smoothstep(1.0, 5.0, td_surf_eye);
        if (near > 0.0) foam *= 1.0 - 0.9 * near * roll * smoothstep(0.02, -0.10, td_surf_vnoise(q * 2.7, 90u) + 0.7 * (f.y - 0.5) + 0.3 * (f.x - 0.74) - 0.20 - 0.22 * near);
    }
    if (td_surf_sand()) {
        // The line the water ends in is white: a hand's breadth of froth while it runs up, broken here and there, a thread when it
        // comes to rest. Before it lies wet sand, with what little the water has left there.
        float thin = max(footprint, 0.004), in_ = smoothstep(-thin, thin, td_surf_front), u = td_surf1.x + 23.0 * td_surf_drift.y;
        float broad = (0.03 + 0.34 * td_surf_vnoise(vec2(1.3 * u, 2.0), 125u) * td_surf_vnoise(vec2(0.37 * u, 4.0), 126u)) * (0.3 + 1.2 * fresh);
        float bits = 0.6 * td_surf_vnoise(td_surf1.xy * 13.0, 127u) + 0.4 * td_surf_vnoise(td_surf1.xy * 31.0, 128u);
        float rim = in_ * (1.0 - smoothstep(0.55 * broad, broad + 2.0 * thin, td_surf_front + 0.10 * (bits - 0.5))) * smoothstep(0.08, 0.45, td_surf0.x);
        foam = max(foam * mix(0.3 * (1.0 - smoothstep(0.15, 0.4, td_surf0.x)), 1.0, in_), rim * (0.72 + 0.28 * bits));
        relief *= in_;
    }
    return foam;
}

float td_surf_soft = 1.0;   // how much of this pixel the spray covers

float td_surf_dusk = 1.0;   // how much light this drop or clod gets

// Spray: a torn cloud of fine drops with soft edges, larger drops in it; no two puffs are alike and each changes as it
// flies. Or (its number is over a half) a clod of froth the roller throws up, with a torn outline and a shaded side.
// False: nothing here.
bool td_surf_spray() {
    vec2 q = td_surf1.xy;
    float r = length(q), seed = td_surf0.y * 255.0, age = 1.0 - td_surf0.x, turn = seed * 2.399, a;
    if (r > 1.0) return false;
    vec2 upright = q;
    q = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * q;
    if (td_surf0.y > 0.5) {
        vec2 at = q * (1.5 + 3.0 * (td_surf1.z - 1.0)) + seed * vec2(3.7, 1.9), boil = TD_SURF_CLOCK * vec2(0.9, -1.3);
        float n = 0.50 * td_surf_vnoise(at + boil, 72u) + 0.30 * td_surf_vnoise(at * 2.6 - boil, 73u) + 0.20 * td_surf_vnoise(at * 6.3 + 2.0 * boil, 76u);
        float fine = clamp(fwidth(r), 0.04, 0.5);
        // (its foot sinks into the froth it lies in)
        a = td_surf0.x * smoothstep(0.0, 0.20 + fine, 0.16 + 1.05 * n - r - 1.3 * (1.0 - smoothstep(0.8, 3.0, td_surf_eye))) * smoothstep(-0.85, -0.15, upright.y + 0.8 * (n - 0.5));
        td_surf_dusk = mix(0.56, 1.0, smoothstep(-0.65, 0.45, upright.y + 1.6 * (n - 0.5))) * (0.82 + 0.30 * td_surf_vnoise(at * 5.1 + boil, 86u));
    } else {
        vec2 at = q * 1.6 + seed * vec2(3.7, 1.9), drift = age * vec2(0.9, -0.7);
        at += 0.7 * vec2(td_surf_vnoise(at * 1.3 + drift, 75u), td_surf_vnoise(at * 1.3 + 7.0 - drift, 75u));
        float n = 0.50 * td_surf_vnoise(at + drift, 72u) + 0.28 * td_surf_vnoise(at * 2.7 - drift, 73u) + 0.22 * td_surf_vnoise(at * 7.1 + 2.0 * drift, 76u);
        // (thick where the noise is high, thinning out from the middle)
        float body = td_surf0.x * smoothstep(0.26, 1.0, 1.9 * n - 0.45 + 0.30 * (1.0 - r) - 0.45 * r * r);
        // (before the very eye a puff is no cloud but drops: kept by lot its mist would stand there as a screen of dots)
        a = 0.60 * body * (1.0 - smoothstep(0.35, 1.0, r)) * smoothstep(2.5, 8.0, td_surf_eye);
        td_surf_dusk = 0.80 + 0.18 * n;
        // drops: rags of water a hand long, few; drops of a finger's width; many small ones. Every row of cells is shifted by
        // its own amount; a drop finer than a pixel covers a part of it and fades out
        for (int l = 0; l < 3; l++) {
            vec2 g = q * clamp((td_surf1.z - 1.0) * (l == 0 ? 4.5 : l == 1 ? 12.0 : 31.0), l == 0 ? 2.2 : 5.0, 48.0);
            g = l == 0 ? g : l == 1 ? mat2(0.83, 0.56, -0.56, 0.83) * g : mat2(0.40, 0.92, -0.92, 0.40) * g;
            g += seed * 17.0 + 40.0 * float(l);
            g.x += 7.0 * td_foam_hash(ivec2(int(floor(g.y)), l), 77u) + age * 2.0;
            vec2 i = floor(g), h = td_foam_hash2(ivec2(i) + 311 * l, 71u), f = g - i - 0.28 - 0.44 * h.yx;
            float size = (l == 0 ? 0.06 : 0.035) + 0.26 * h.x * h.x * h.x, wide = max(fwidth(g.x) + fwidth(g.y), 2e-3) * 0.5;
            float d = length(f * vec2(1.0, 0.55 + 0.45 * h.y)) + (l == 0 ? 0.16 * (td_surf_vnoise(g * 3.3, 85u) - 0.5) : 0.0);
            float cover = min(1.0, 1.6 * size / wide);
            float drop = (1.0 - smoothstep(0.7 * size - 0.35 * wide, size + 0.65 * wide, d)) * cover * cover;
            float here = drop * step(td_foam_hash(ivec2(i) + 97 * l, 74u), (l == 0 ? 0.55 : 0.9) * body + 0.20 * td_surf0.x * (1.0 - r));
            if (here > a) { a = here; td_surf_dusk = 0.66 + 0.36 * h.y; }
        }
    }
    a *= smoothstep(0.5, 1.2, td_surf_eye);
    // The game draws its own water after this, and none behind a pixel that is kept: so the mist keeps pixels by lot,
    // as many as it is dense, and these cover most of what is behind them; more of it is kept, and thinner, against the
    // sky, which is there behind the pixel.
    td_surf_soft = clamp(a, td_surf_up > 0.0 ? 0.40 : 0.60, 1.0);
    float lot = fract(52.9829189 * fract(dot(gl_FragCoord.xy + 5.588238 * TD_SURF_FRAME + seed * vec2(7.0, 3.0), vec2(0.06711056, 0.00583715))));
    return lot * td_surf_soft < a;
}

// The pixel as it is drawn: wet ground is darker, spray is thin.
void td_surf_out(inout vec4 color, float layer_dist) {
    // (Photon lets no water look thinner than a block: the film on the sand and the last of the water do. The same for the
    // surf's sheet and the game's own water, so that no border shows between them)
    if (td_surf1.w < 0.5 && (td_surf_on() || isEyeInWater != 1)) {
        float thin = exp(-(td_water_absorption().r + WATER_SCATTERING) * layer_dist), bare = (1.0 - color.a) / max(td_water_through, 1e-3);
        td_water_through = thin;
        color.a = 1.0 - clamp(bare, 0.0, 1.0) * thin * (1.0 - td_surf_wet(layer_dist));
    }
    if (td_surf1.w > 0.5) td_water_through = color.a = 1.0;   // (its share of the pixel is td_surf_soft)
    // (what is hidden is so for all colours: Photon sets the share of red against td_water_through)
    color.a = 1.0 - (1.0 - color.a) * (1.0 - max(td_surf_turbid(), max(td_surf_missed, td_surf_veil)));
    // (sand shines like a mirror where the water has just left it; then it drinks the film, and is only dark)
    if (td_surf_sand()) color.rgb *= mix(1.0, 0.12 + 0.88 * exp(0.8 * min(td_surf_front, 0.0)), 1.0 - clamp(td_wave_foam, 0.0, 1.0));
    color *= td_surf_soft;
}

// Whether the mesh shows nothing at this pixel: between the drops of the spray, on dry sand; and a sheet of falling water
// before the very eye is no wall but drops and mist, the thinner the nearer it is.
bool td_surf_gone() {
    if (td_surf1.w > 0.5) return !td_surf_spray();
    if (td_surf_sand()) return td_surf_edge() < 0.0;
    // (the lip is closed: its inside shows only where its thin edge is folded into itself between two paths)
    if (isEyeInWater != 1 && td_surf_behind > 0.1 && td_surf_lip() > 0.5) return true;
    float close = isEyeInWater == 1 ? 0.0 : 1.0 - smoothstep(0.35, 1.4, td_surf_eye);
    close *= max(td_surf_lip(), smoothstep(0.2, 0.5, 1.0 - abs(normalize(td_surf_normal).y)));
    if (close <= 0.0) return false;
    float drops = td_surf_vnoise(gl_FragCoord.xy * 0.11 + vec2(0.0, 31.0 * TD_SURF_CLOCK), 79u);
    return mix(td_foam_hash(ivec2(gl_FragCoord.xy) + ivec2(int(TD_SURF_FRAME) * 71, 0), 80u), drops, 0.35) < 1.08 * close;
}

float td_surf_steep() { return (1.0 - smoothstep(0.55, 0.97, normalize(td_surf_normal).y)) * min(12.0 * td_surf0.w, 1.0); }

// The daylight inside a standing wave, as a share of that in open water: it comes in through the back and the crest, so the
// face is bright and green where the wave is thin, darker and bluer down towards its foot; the streaks drawn up it are
// ridges and hollows of the clear water, that gather the light and let it go.
vec3 td_surf_inside() {
    if (!td_surf_on() || td_surf1.w != 0.0) return vec3(1.0);
    // (in the thin lip the light is thrown to and fro between its two sides before it comes out: it has gone a longer way
    // than the lip is thick, and is no whiter than that of the water beside it)
    float z = mix(td_surf0.z, max(td_surf0.z, 1.3), smoothstep(0.0, 0.3, td_surf_lip()));
    vec3 light = mix(vec3(1.0), 1.5 * exp(-td_water_absorption() * 1.1 * z - 0.13 * z) * (1.0 + 0.55 * td_surf_comb), td_surf_steep());
    // (and what is seen through it is the wave's face in the shade of the tube)
    return light * mix(1.0, 1.0 - 0.7 * exp(-0.9 * td_surf0.z), smoothstep(0.0, 0.3, td_surf_lip()));
}

/*
    Light through a wave: sunlight that enters the crest's back comes out of its face towards the viewer, green, the
    brighter the thinner the water and the more the viewer looks towards the sun; and the sky's light through it.
    sun: the sunlight here; LoV: the cosine between the light's and the viewer's directions (-1: towards the sun); NoL:
    the surface's towards the light (the light comes in at the other side: most where this side faces away from it).
*/
vec3 td_surf_glow(vec3 sun, vec3 sky, float LoV, float NoL, vec3 absorption) {
    // (white water is no wall: the sun's light goes through its froth and is thrown to and fro between its heaps, so that
    // the side that lies in the shade is grey, not the blue of the sky alone)
    vec3 froth = sun * td_wave_foam * 0.020 * (1.0 - clamp(NoL, 0.0, 1.0));
    froth += sun * td_surf_focus * max(light_dir.y, 0.0) * (1.0 / 3.14159);
    if (!td_surf_on() || td_surf1.w != 0.0) return froth;
    float steep = td_surf_steep();
    float th = td_surf0.z;
    vec3 through = exp(-absorption * (0.6 + 1.6 * th));
    float toward = clamp(0.5 - 0.5 * LoV, 0.0, 1.0);
    float phase = (0.05 + 0.55 * pow(toward, 5.0)) * (1.0 - 0.6 * clamp(NoL, 0.0, 1.0));
    // (bubbles and sand in the wave take the more of it the thicker it is)
    float mass = (1.0 - exp(-2.5 * th)) * exp(-0.75 * th * (1.0 + 0.6 * td_surf_comb));
    // (through the face of a small wave the ground is seen, whose light this would be once more)
    mass *= mix(smoothstep(0.5, 2.3, th), 1.0, smoothstep(0.0, 0.3, td_surf_lip()));
    return (sun * phase + sky * 0.10) * through * vec3(0.55, 1.0, 0.86) * mass * steep * (1.0 - 0.8 * td_surf0.x) * (1.0 + 0.45 * td_surf_comb) + froth;
}
#endif

#endif // TD_PHOTON_SURF_INCLUDED
