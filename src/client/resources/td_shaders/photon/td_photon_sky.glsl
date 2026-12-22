/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Photon's sun disc is as bright as 1 / its solid angle: about 260 times the light of the sky
    around it at the default 2 degrees, so even 1 % of it outshines a grey cloud deck. Photon's
    own cumulus count what is left below 7.5 % as nothing (cumulus.glsl, min_transmittance); the
    weather's clouds stop marching at 1 % and give back what is left (0.4 to 1 % under any deck),
    so a crisp sun shone through the thickest cloud. Behind them the discs of the sun and moon now
    fade as they do behind Photon's own clouds. Everything else in the sky (and the clouds) is
    left as it was: draw_sky still multiplies by the transmittance afterwards.
*/

float td_photon_disc_visibility(float clouds_transmittance) {
    if (!td_active()) {
        return 1.0;
    }
    float t = clamp01(clouds_transmittance);
    // times t (in draw_sky), the disc's share is linear_step(0.075, 1, t)
    return linear_step(0.075, 1.0, t) / max(t, 0.075);
}

#if defined PROGRAM_DEFERRED4 && defined WORLD_OVERWORLD
#include "/include/sky/projection.glsl"

// Below the horizon, where nothing is drawn any more: under a closed sky the colour of the sky's map there, which the last
// chunks fade into too (td_photon_storms.glsl), not the blue of sunlit air.
vec3 td_photon_under(vec3 sky, vec3 dir) {
    if (dir.y >= 0.0 || uSkyClosed < 0.01 || !td_replaces_clouds()) {
        return sky;
    }
    vec3 map = texture(colortex4, project_sky(normalize(vec3(dir.x, min(dir.y, -0.1), dir.z)))).rgb;
    return mix(sky, map, smoothstep(0.0, 0.15, uSkyClosed));
}
#endif
