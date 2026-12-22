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
uniform sampler2D uRiverTex;     // 1 texel per block: flow x, z (blocks/s), white water 0..1, 1 where water runs (< 0: the sea waves kept off)

// How much of the sea's waves come here past the land about (0..1, a share of their energy): the sea state's cells are 64
// blocks wide, wider than many an inlet.
float td_open_water(vec2 scene_xz) {
    if (uRiverBox.z <= 0.0) return 1.0;
    vec2 uv = (cameraPositionFract.xz + scene_xz - uRiverBox.xy) / uRiverBox.z;
    vec2 e = min(uv, 1.0 - uv);
    float inside = smoothstep(0.0, 0.12, min(e.x, e.y));
    if (inside <= 0.0) return 1.0;
    return 1.0 - inside * clamp(-textureLod(uRiverTex, uv, 0.0).w, 0.0, 1.0);
}

#endif // TD_PHOTON_LEE_INCLUDED
