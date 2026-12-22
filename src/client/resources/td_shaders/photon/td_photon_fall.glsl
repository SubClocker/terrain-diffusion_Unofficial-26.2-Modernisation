/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Falling water: the upright sides of a river's water where its surface drops, by one block or by many.

    The texture of the rivers says for each column by a fall how high the lip lies (RiverSurface.lips). So each point knows how
    far its water has fallen, h, and for how long: tau = ((v0^2 + 2 g h)^(1/2) - v0) / g, v0 its speed over the lip. What the
    water carried over the lip at one moment stays together on its way down: a pattern of the place along the lip and of
    the time (clock - tau) moves with the speed of a free fall and is drawn out as the water gets faster, all of itself.
    At the lip the sheet is still whole and clear, with threads of white; air breaks in and closes it further down, but
    for gaps that fall with it (jets of water roughen and break up in air: Ervine and Falvey 1987).
    The pattern lies in space, not on the block's sides, so that it runs on round their corners.
*/
#if !defined TD_PHOTON_FALL_INCLUDED
#define TD_PHOTON_FALL_INCLUDED

#include "/include/td/td_photon_river.glsl"

const float TD_FALL_G = 9.81;   // blocks/s^2: a fall is as long as it looks

struct TdFall {
    bool on;
    float lip, foot;   // y of the surfaces it falls from and to
    float speed;       // blocks/s over the lip
};

// The fall that the water in the column at scene_xz belongs to; y: the height looked at.
TdFall td_fall_at(vec2 scene_xz, float y) {
    TdFall f = TdFall(false, 0.0, 0.0, 0.0);
    if (uRiverBox.z <= 0.0) return f;
    vec2 q = cameraPositionFract.xz + scene_xz - uRiverBox.xy;
    if (min(q.x, q.y) < 0.0 || max(q.x, q.y) >= uRiverBox.z) return f;
    vec4 t = texelFetch(uRiverWakeTex, ivec2(q) + ivec2(0, 1280), 0);
    if (t.w < 0.5 || t.z <= 0.0) return f;   // (no river; no fall by it)
    // (the blocks' heights are given less a multiple of 1024; water stands 8/9 high in its block)
    f.lip = y + mod(t.x + 8.0 / 9.0 - y + 512.0, 1024.0) - 512.0;
    f.foot = f.lip - mod(t.x - t.y, 1024.0);
    f.speed = clamp(t.z, 0.8, 8.0);
    f.on = y < f.lip + 0.2 && y > f.foot - 1.5;
    return f;
}

// The light on the side of falling water. The game takes a level of sky light away in every block of water, though the
// curtain hangs in the open air: only its topmost block kept all of it, and as Photon's mirrored sky and its light fall off
// within the first levels, a line ran across every fall one block under its lip.
vec2 td_fall_light(vec2 light, vec3 scene, vec3 side) {
    if (light.y < 0.5 || abs(side.y) > 0.5) return light;
    TdFall f = td_fall_at(scene.xz - 0.5 * side.xz, float(cameraPositionInt.y) + cameraPositionFract.y + scene.y);
    return f.on ? vec2(light.x, min(light.y + 2.0 / 15.0, 1.0)) : light;
}

// The height up to which the river's column at scene_xz holds water, its own or a fall's; y: a height near it. Far below: none.
float td_fall_top(vec2 scene_xz, float y) {
    vec2 q = cameraPositionFract.xz + scene_xz - uRiverBox.xy;
    if (uRiverBox.z <= 0.0 || min(q.x, q.y) < 0.0 || max(q.x, q.y) >= uRiverBox.z) return -1e6;
    float w = texelFetch(uRiverWakeTex, ivec2(q) + ivec2(0, 1280), 0).w;
    return w < 0.5 ? -1e6 : y + mod(w - 1.0 + 8.0 / 9.0 - y + 512.0, 1024.0) - 512.0;
}

// Whether a side of falling water is looked at from its own water and from above, or through the river's surface at all: from
// there the river runs over the lip and out of sight. The game draws that side all the same, and with it the blocks of the
// fall, and of the next step beside it, stood in the lip like boxes of glass.
bool td_fall_gone(vec3 scene, vec3 side) {
    if (abs(side.y) > 0.5) return false;
    float eye = float(cameraPositionInt.y) + cameraPositionFract.y, y = eye + scene.y;
    float a = td_fall_top(scene.xz - 0.3 * side.xz, y), b = td_fall_top(scene.xz + 0.3 * side.xz, y);
    bool here = y < a + 0.02, there = y < b + 0.02;   // (water on one side of it, none on the other)
    if (here == there) return false;
    float top = here ? a : b;
    if (eye <= top) return false;
    if (dot(scene.xz, side.xz) * (here ? 1.0 : -1.0) > 0.0) return true;
    // (where the line of sight comes down to the height of the lip: over the river, or over the open beside the fall)
    vec2 over = scene.xz * clamp((top - eye) / min(scene.y, -1e-4), 0.0, 1.0);
    return abs(td_fall_top(over, top) - top) < 0.05 && y < top - 0.02;
}

// Value noise of k cells a block across and m cells a second, x its value and yz its slope in x and z. The clock comes round
// after 819.2 s: m times that must be whole.
vec3 td_fall_noise(vec2 at, float time, int k, float m, uint salt) {
    vec2 q = (cameraPositionFract.xz + at) * float(k), i = floor(q), f = q - i;
    ivec2 c = cameraPositionInt.xz * k + ivec2(i);
    float s = time * m, j = floor(s), g = s - j, turn = 819.2 * m;
    uint s0 = salt + uint(mod(j, turn)) * 8u, s1 = salt + uint(mod(j + 1.0, turn)) * 8u;
    vec2 u = f * f * (3.0 - 2.0 * f), du = 6.0 * f * (1.0 - f) * float(k);
    g = g * g * (3.0 - 2.0 * g);
    float a = mix(td_foam_hash(c, s0), td_foam_hash(c, s1), g), b = mix(td_foam_hash(c + ivec2(1, 0), s0), td_foam_hash(c + ivec2(1, 0), s1), g);
    float d = mix(td_foam_hash(c + ivec2(0, 1), s0), td_foam_hash(c + ivec2(0, 1), s1), g), e = mix(td_foam_hash(c + ivec2(1, 1), s0), td_foam_hash(c + ivec2(1, 1), s1), g);
    float n = a - b - d + e;
    return vec3(a + (b - a) * u.x + (d - a) * u.y + n * u.x * u.y, du * (vec2(b - a, d - a) + n * u.yx));
}

/*
    The white of the water that left the lip at this place, late seconds ago (negative: it has still so long to go): how much
    of it covers the water here (0..1) for a mean of cover, light its brightness, relief its slope in x and z.
*/
float td_fall_white(vec2 at, float late, float cover, float footprint, out float light, out vec2 relief) {
    float time = uRiverBox.w * 3.2 - late;
    float near = 1.0 - smoothstep(0.03, 0.14, footprint), mid = 1.0 - smoothstep(0.10, 0.45, footprint);
    // threads that run together and part again
    vec2 sway = td_fall_noise(at, time, 2, 2.5, 401u).yz;
    vec2 p = at + 0.035 * vec2(sway.y, -sway.x);
    const vec3 none = vec3(0.5, 0.0, 0.0);
    vec3 thread = td_fall_noise(p, time, 3, 1.25, 402u), lump = none, fine = none, spray = none;
    if (mid > 0.0) lump = mix(none, td_fall_noise(p, time, 6, 6.25, 403u), mid);
    if (near > 0.0) {
        fine = mix(none, td_fall_noise(p + 0.06 * (lump.x - 0.5), time + 0.02 * thread.x, 14, 12.5, 404u), near);
        spray = mix(none, td_fall_noise(p + 0.05 * (fine.x - 0.5), time + 0.03 * lump.x, 27, 25.0, 405u), near);
    }
    // (some of it comes down in broad veils, with wide gaps beside them: the river brings here more water and there less)
    float broad = smoothstep(0.28, 0.72, td_fall_noise(at, time, 1, 0.3125, 406u).x);
    cover *= 1.0 + 0.62 * (broad - 0.55) * (1.0 - smoothstep(0.90, 0.97, cover));
    vec3 sum = 0.36 * thread + 0.32 * lump + 0.20 * fine + 0.12 * spray;
    float f = smoothstep(0.24, 0.76, sum.x + 0.10 * (broad - 0.5)), soft = 0.12 + 0.38 * (1.0 - mid);
    float white = smoothstep(1.0 - cover - soft, 1.0 - cover + soft, f);
    // thick threads stand out and are bright, what lies between them is in their shade
    light = 0.42 + 0.58 * smoothstep(0.28, 0.72, 0.24 * thread.x + 0.34 * lump.x + 0.24 * fine.x + 0.18 * spray.x);
    relief = 0.18 * thread.yz + 0.11 * lump.yz + 0.040 * fine.yz + 0.012 * spray.yz;
    return mix(cover, white, 0.35 + 0.65 * mid);
}

#endif // TD_PHOTON_FALL_INCLUDED
