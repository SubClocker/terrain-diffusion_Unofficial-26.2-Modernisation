/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Photon's colour grading pass (c19_color_grading): the colour that follows the air temperature
    (td_temperature_grade, applied before Photon's own grading and tone mapping, in its working
    space, Rec. 2020) and the heat shimmer over hot ground, which reads the scene a pixel or two
    off where the surface is 25 m to 2.5 km away, in the midday sun only. The shimmer reads the
    depth twice and the scene once; it does nothing where uTempGrade.z is 0 (cold, damp, cloudy,
    raining, indoors, or turned off).
*/

uniform sampler2D depthtex0;
uniform float near;
uniform float far;

const vec3 td_photon_lum_weights = vec3(0.2627, 0.6780, 0.0593);   // Rec. 2020

// Distance along the view (blocks) of the surface at a screen texel; 1e9 for the sky, -1 for the hand.
float td_photon_view_distance(ivec2 texel) {
    float depth = texelFetch(depthtex0, ivec2(vec2(texel) * taau_render_scale), 0).x;
    if (depth >= 1.0) return 1e9;
    if (depth < hand_depth) return -1.0;
    float z = 2.0 * depth - 1.0;
    return 2.0 * near * far / (far + near - z * (far - near));
}

// The texel to read the scene from: shifted by the shimmer, never onto something nearer.
ivec2 td_photon_shimmer_texel(ivec2 texel) {
    if (uTempGrade.z <= 0.0 || time_noon <= 0.0) return texel;
    float dist = td_photon_view_distance(texel);
    if (dist <= 0.0 || dist >= 1e9) return texel;
    vec2 res = 1.0 / view_pixel_size;
    vec2 offset = td_heat_shimmer_offset(uv, dist, res) * time_noon;
    ivec2 shifted = clamp(ivec2(gl_FragCoord.xy + offset * res), ivec2(0), ivec2(res) - 1);
    if (shifted == texel) return texel;
    float shifted_dist = td_photon_view_distance(shifted);
    // the sky behind (a mirage) is fine; a nearer surface (a tree, a mob) would smear forwards
    return shifted_dist < 0.85 * dist ? texel : shifted;
}
