/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The mod's map of the water about the player, and the lee of the land in it.
*/
#if !defined TD_PHOTON_LEE_INCLUDED
#define TD_PHOTON_LEE_INCLUDED

#if !defined TD_CAMERA_INT_DECLARED
#define TD_CAMERA_INT_DECLARED
uniform ivec3 cameraPositionInt;
uniform vec3 cameraPositionFract;
#endif

uniform vec4 uRiverBox;          // the river texture's NW corner (xy, blocks, relative to the camera's block), its size (z, blocks; 0 none), the waves' clock in cycles of 3.2 s (w)
uniform sampler2D uRiverWakeTex;     // (from texel 0, 1024 on, 256 x 256) 1 texel per block: flow x, z (blocks/s), white water 0..1, 1 where water runs (< 0: the sea waves kept off)

const vec2 TD_WAKE_TEXEL = 1.0 / vec2(1024.0, 1536.0);

// The river's texel at uv (0..1) of its box, in the texture it shares with the wakes.
vec4 td_river_texel(vec2 uv) {
    return textureLod(uRiverWakeTex, (vec2(0.0, 1024.0) + clamp(uv * 256.0, 0.5, 255.5)) * TD_WAKE_TEXEL, 0.0);
}

// What the sea does there: the share of its waves' energy that comes there, how much the surf's sheet covers it, how much of
// the water's look is a river's (each 0..1), 0. RiverSurface.sea.
vec4 td_sea_texel(vec2 uv) {
    return textureLod(uRiverWakeTex, (vec2(512.0, 1280.0) + clamp(uv * 256.0, 0.5, 255.5)) * TD_WAKE_TEXEL, 0.0);
}

// The sea's bed as the surf shows it: how deep it lies (blocks; 0 none known), what light it sends back. RiverSurface.bed.
vec4 td_bed_texel(vec2 uv) {
    return textureLod(uRiverWakeTex, (vec2(256.0, 1280.0) + clamp(uv * 256.0, 0.5, 255.5)) * TD_WAKE_TEXEL, 0.0);
}

// How much of the sea's waves come here past the land about (0..1, a share of their energy): the sea state's cells are 64
// blocks wide, wider than many an inlet.
float td_open_water(vec2 scene_xz) {
    if (uRiverBox.z <= 0.0) return 1.0;
    vec2 uv = (cameraPositionFract.xz + scene_xz - uRiverBox.xy) / uRiverBox.z;
    vec2 e = min(uv, 1.0 - uv);
    float inside = smoothstep(0.0, 0.12, min(e.x, e.y));
    if (inside <= 0.0) return 1.0;
    return 1.0 - inside * (1.0 - clamp(td_sea_texel(uv).x, 0.0, 1.0));
}

#endif // TD_PHOTON_LEE_INCLUDED
