/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Heave of the water surface with the regional weather's waves (td_photon_waves.glsl): the waves of
    4 blocks and longer (the 8 longest), over water deeper than twice to four times their height (so block
    sides at the shore stay covered), at most 0.4 blocks; the normals carry the rest. Replaces Photon's single
    sine (which also ran along x and the vertical, world_pos.xy, instead of x and z).
*/
#if !defined TD_PHOTON_HEAVE_INCLUDED
#define TD_PHOTON_HEAVE_INCLUDED

#include "/include/td/td_photon_waves.glsl"

float td_wave_heave(vec3 world_pos, float skylight) {
    if (uWaveCtl.z < 0.5 || abs(world_pos.y - uSeaLevelY) > 1.5) return 0.0;
    vec3 scene = world_pos - cameraPosition;
    TdWaveState st = td_wave_prepare(scene.xz, world_pos.y, -1.0, skylight);
    // only over water deep enough for the waves (block sides at the shore stay covered)
    float hs = st.hs_total;
    if (st.sea.depth <= 0.0 || hs < 0.05) return 0.0;
    float gate = smoothstep(2.0 * hs, 4.0 * hs, st.sea.depth);
    if (gate <= 0.0) return 0.0;
    float y = td_wave_height(st, td_wave_p(scene.xz), 8, 4.0, 1e9);
#ifdef LOD_MOD_ACTIVE
    float fade = length(scene.xz) / far;
    gate *= exp2(-8.0 * fade * fade * fade);
#endif
    return clamp(y, -0.4, 0.4) * gate;
}

#endif // TD_PHOTON_HEAVE_INCLUDED
