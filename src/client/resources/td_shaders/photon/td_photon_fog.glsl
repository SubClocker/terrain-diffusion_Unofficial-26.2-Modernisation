/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The weather's mist and fog in Photon's air fog: the mist of falling rain and snow (thicker in
    heavier rain, much thicker in snow, streaked along a strong wind) and fog lying on the ground
    (radiation fog in the valleys at dawn, sea fog), see td_mist_sigma and td_ground_fog_sigma.
    Photon's own fixed rain fog is off while the weather is on (weather/fog.glsl), so this replaces it.

    Photon's fog density is an airmass that it multiplies by its Mie extinction coefficient: the
    weather's extinction is divided by that coefficient here, so the optical depth comes out right.

    The weather's air is outdoor air: under a roof or in a cave (little skylight at the eye and at
    what is seen) it is left out, else a cave under a foggy valley or a snowstorm would fill with
    black fog (the fog's sky-lit glow is dimmed by skylight but its extinction would stay).
*/

#if !defined TD_PHOTON_FOG
#define TD_PHOTON_FOG

// How much of the weather's air reaches a place with this skylight (0..1): none below 0.3, all above 0.8
float td_fog_outdoors(float skylight) {
    return clamp((skylight - 0.3) * 2.0, 0.0, 1.0);
}

// Mie airmass over one step of step_length blocks at world_pos, eye the start of the ray; outdoors from
// td_fog_outdoors. The ground fog is integrated exactly over the step's stretch of the ray (the steps tile
// it from the eye), not sampled at one dithered point, so a thin layer under few long steps doesn't flicker.
// world_pos and eye are Photon's (cameraPosition + scene position, Iris' shifted frame): moved to the
// true world here.
float td_photon_fog_density(vec3 world_pos, vec3 eye, float step_length, float mie, float outdoors) {
    if (uWeatherActive < 0.5 || outdoors <= 0.0) return 0.0;
    world_pos.y += td_drop(world_pos.xz - cameraPosition.xz);   // its height over the round Earth
    world_pos = td_world_unshift(world_pos, cameraPosition);
    eye = td_world_unshift(eye, cameraPosition);
    float mpb = td_mpb();
    float t = distance(world_pos, eye);
    float s = td_mist_sigma(world_pos, t * mpb) * step_length;
    vec2 gf = td_ground_fog(world_pos.xz);
    if (gf.x > 0.01 && t > 0.0) {
        vec3 dir = (world_pos - eye) / t;
        float a = floor(t / step_length) * step_length;
        s += td_ground_fog_body(world_pos) * td_ground_fog_depth(eye + dir * a, eye + dir * (a + step_length), gf.y);
    }
    return outdoors * s * mpb / max(mie, 1e-6);
}

/*
    The same over a whole ray at once (Photon's analytic fog), the part of the ray below the cloud base
    and within the first 11.5 km (where the rain curtains take over):
    - the rain and snow mist, which varies smoothly up to the cloud base: three points along it;
    - the ground fog, which has a sharp flat top: the depth into it is integrated exactly along the
      ray (from the eye up to the top above it when looking up, from where the ray comes down
      through the top when the eye is above it), its density averaged over three points of that.
*/
float td_photon_fog_density_analytic(vec3 origin, vec3 dir, float len, float mie, float outdoors) {
    if (uWeatherActive < 0.5 || outdoors <= 0.0) return 0.0;
    origin = td_world_unshift(origin, cameraPosition);   // Photon's shifted frame to the true world
    float mpb = td_mpb();
    float inside = min(len, 11500.0 / mpb);
    if (dir.y > 1e-4) inside = min(inside, max(uCloudBaseAltitudeY - origin.y, 0.0) / dir.y);
    if (inside <= 0.0) return 0.0;
    float s = (td_mist_sigma(origin, 0.0)
            + 4.0 * td_mist_sigma(origin + dir * (0.5 * inside), 0.5 * inside * mpb)
            + td_mist_sigma(origin + dir * inside, inside * mpb)) / 6.0 * inside;

    // the ground fog: its depth along the ray exactly (td_ground_fog_depth), its own density (patches,
    // wisps) averaged over three points of the part of the ray inside it
    vec2 gf = td_ground_fog(origin.xz);
    if (gf.x <= 0.01) gf = td_ground_fog((origin + dir * inside).xz);   // above clear ground: the fog ahead
    if (gf.x > 0.01) {
        float u0 = (gf.y - td_alt(origin.y)) / 25.0, k = -dir.y * mpb / 25.0;   // u: 0 at the top, 1 25 m under it
        float t0 = 0.0, t1 = inside;
        if (k > 1e-6) t0 = clamp(-u0 / k, 0.0, inside);         // looking down: from where the ray enters the fog
        else if (k < -1e-6) t1 = clamp(-u0 / k, 0.0, inside);   // looking up: until it leaves through the top
        float depth = td_ground_fog_depth(origin + dir * t0, origin + dir * t1, gf.y);
        if (depth > 0.0 && t1 > t0) {
            float d = t1 - t0;   // samples just inside both ends, so the ends don't fall on the top itself
            s += depth * (td_ground_fog_body(origin + dir * (t0 + 0.02 * d))
                + 4.0 * td_ground_fog_body(origin + dir * (t0 + 0.5 * d))
                + td_ground_fog_body(origin + dir * (t0 + 0.98 * d))) / 6.0;
        }
    }
    return outdoors * s * mpb / max(mie, 1e-6);
}

#endif // TD_PHOTON_FOG
