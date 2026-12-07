/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Photon's colour grading pass (c19_color_grading): the colour that follows the air temperature
    (td_temperature_grade, applied before Photon's own grading and tone mapping, in its working
    space, Rec. 2020) and the heat shimmer over hot ground, which reads the scene a fraction of a
    pixel to a pixel or two off, mostly far off and low over the ground (grazing views), around
    noon only. The shimmer reads the depth twice and the scene once (filtered, so the wobble is
    smooth); it does nothing where uTempGrade.z is 0 (cold, damp, cloudy, raining, indoors,
    underwater, or turned off).
*/

uniform sampler2D depthtex0;
uniform float far;
uniform float time_midnight;
uniform mat4 gbufferProjectionInverse;
uniform mat4 gbufferModelViewInverse;

const vec3 td_photon_lum_weights = vec3(0.2627, 0.6780, 0.0593);   // Rec. 2020

// The depth at a screen texel (depthtex0 is drawn at the TAAU render scale).
float td_photon_depth(ivec2 texel) {
    return texelFetch(depthtex0, ivec2(vec2(texel) * taau_render_scale), 0).x;
}

// View-space position of the surface at screen uv with the given depth.
vec3 td_photon_view_pos(vec2 screen_uv, float depth) {
    vec4 p = gbufferProjectionInverse * vec4(vec3(screen_uv, depth) * 2.0 - 1.0, 1.0);
    return p.xyz / p.w;
}

// The scene colour, shifted by the heat shimmer where there is any (never onto a nearer surface).
vec3 td_photon_scene(ivec2 texel) {
    vec3 plain = texelFetch(colortex5, texel, 0).rgb;
    // around noon only: Photon's time_noon is a broad daytime factor, its cube peaks at midday
    float noon = time_noon * time_noon * time_noon;
    if (uTempGrade.z <= 0.0 || noon <= 0.0) return plain;
    float depth = td_photon_depth(texel);
    if (depth >= 1.0 || depth < hand_depth) return plain;   // sky, hand
    vec3 view = td_photon_view_pos(uv, depth);
    float dist = length(view);
    // grazing views (far ground near the horizon) shimmer; looking down at the ground barely does
    float elevation = (mat3(gbufferModelViewInverse) * view).y / max(dist, 1e-3);
    float grazing = 1.0 - smoothstep(0.06, 0.35, abs(elevation));
    vec2 res = 1.0 / view_pixel_size;
    vec2 offset = td_heat_shimmer_offset(uv, dist, far, res) * (noon * grazing);
    vec2 shifted_px = gl_FragCoord.xy + offset * res;
    if (dot(offset * res, offset * res) < 1e-4) return plain;
    ivec2 shifted = clamp(ivec2(shifted_px), ivec2(0), ivec2(res) - 1);
    float shifted_depth = td_photon_depth(shifted);
    if (shifted_depth < 1.0) {
        // the sky behind (a mirage) is fine; a nearer surface (a tree, a mob) would smear forwards
        float shifted_dist = length(td_photon_view_pos((vec2(shifted) + 0.5) * view_pixel_size, shifted_depth));
        if (shifted_depth < hand_depth || shifted_dist < 0.85 * dist) return plain;
    }
    // filtered, so sub-pixel offsets move smoothly instead of jumping a whole pixel
    return textureLod(colortex5, clamp(shifted_px, vec2(0.5), res - 0.5) * view_pixel_size, 0.0).rgb;
}
