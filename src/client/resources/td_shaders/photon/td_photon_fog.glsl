/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The weather's mist and fog in Photon's air fog: the mist of falling rain and snow (thicker in
    heavier rain, much thicker in snow, streaked along a strong wind) and fog lying on the ground
    (radiation fog in the valleys at dawn, sea fog), see td_fog_sigma. Photon's own fixed rain fog
    is off while the weather is on (weather/fog.glsl), so this replaces it.

    Photon's fog density is an airmass that it multiplies by its Mie extinction coefficient: the
    weather's extinction is divided by that coefficient here, so the optical depth comes out right.
*/

#if !defined TD_PHOTON_FOG
#define TD_PHOTON_FOG

// Mie airmass over one step of step_length blocks at world_pos, eye the start of the ray
float td_photon_fog_density(vec3 world_pos, vec3 eye, float step_length, float mie) {
    if (uWeatherActive < 0.5) return 0.0;
    float metres = distance(world_pos, eye) * td_mpb();
    return td_fog_sigma(world_pos, metres) * td_mpb() * step_length / max(mie, 1e-6);
}

// The same over a whole ray at once (Photon's analytic fog): the part of the ray below the cloud
// base and within the first 11.5 km (where the rain curtains take over), averaged over three
// points along it (so a ray leaving a valley's fog takes only its share of it)
float td_photon_fog_density_analytic(vec3 origin, vec3 dir, float len, float mie) {
    if (uWeatherActive < 0.5) return 0.0;
    float mpb = td_mpb();
    float inside = min(len, 11500.0 / mpb);
    if (dir.y > 1e-4) inside = min(inside, max(uCloudBaseAltitudeY - origin.y, 0.0) / dir.y);
    if (inside <= 0.0) return 0.0;
    float s = td_fog_sigma(origin, 0.0)
            + 4.0 * td_fog_sigma(origin + dir * (0.5 * inside), 0.5 * inside * mpb)
            + td_fog_sigma(origin + dir * inside, inside * mpb);
    return s / 6.0 * mpb * inside / max(mie, 1e-6);
}

#endif // TD_PHOTON_FOG
