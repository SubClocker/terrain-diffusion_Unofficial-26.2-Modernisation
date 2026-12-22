/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Heave of the water surface with the regional weather's waves (td_photon_waves.glsl, td_wave_heave_of): the
    waves of 4 blocks and longer (the 8 longest), over water deeper than twice to four times their height, softly
    limited to 0.11 blocks up and 0.4 down. Replaces Photon's single sine (which also ran along x and the vertical,
    world_pos.xy, instead of x and z). Cheap tests first: most water vertices are not at sea level or have no sea.
    Under the surf's mesh, which has the waves in its shape, the water does not heave.
*/
#if !defined TD_PHOTON_HEAVE_INCLUDED
#define TD_PHOTON_HEAVE_INCLUDED

#include "/include/td/td_photon_waves.glsl"
#include "/include/td/td_photon_river.glsl"

float td_wave_heave(vec3 world_pos, float skylight) {
    // (round what stands in a river: the tops of the water's faces only, and not those of a cave under it)
    float wake = skylight > 0.2 && fract(world_pos.y + 0.02) > 0.1 ? td_wake_heave(world_pos) : 0.0;
    if (wake != 0.0) return wake;
    if (uWaveCtl.z < 0.5 || abs(world_pos.y - uSeaLevelY) > 1.5) return 0.0;
    vec3 scene = world_pos - cameraPosition;
    TdSea sea = td_wave_in_lee(td_wave_sea(td_wave_world(scene.xz), world_pos.y), td_open_water(scene.xz));
    if (sea.depth <= 0.0 || sea.hs_ws + sea.hs_sw < 0.05) return 0.0;
    float open = 1.0 - td_surf_cover(scene.xz);
    if (open <= 0.0) return 0.0;
    TdWaveState st = td_wave_prepare_sea(sea, scene.xz, -1.0, skylight, 4.0, false);
    return open * td_wave_heave_of(st, td_wave_p(scene.xz), scene, world_pos.y);
}

#endif // TD_PHOTON_HEAVE_INCLUDED
