#if !defined INCLUDE_TD_PHOTON_FAR_AIR
#define INCLUDE_TD_PHOTON_FAR_AIR

// For programs that have the pack's sky map (colortex4).
#include "/include/sky/projection.glsl"

// The colour of that haze: the pack's sky with its clouds just over the horizon, over some 30 degrees to both sides, the
// middle counting most. What is read stands still, between two of the map's 187 columns each time, so that every column
// counts by its weight alone, and only the weights turn with the direction. Reads that turn with it pass over each small
// cloud one after the other, and the haze has upright stripes.
vec3 td_far_air(vec3 direction) {
    const float two = 2.0 * tau / 187.0;
    float turn = (pi + atan(direction.x, -direction.z)) / two, middle = floor(turn) + 0.5;
    vec4 sum = vec4(0.0);
    for (int k = -7; k <= 7; k++) {
        float at = middle + float(k), away = (at - turn) / 7.5;
        sum += sqr(1.0 - away * away) * vec4(texture(colortex4, project_sky(normalize(vec3(-sin(at * two), 0.05, cos(at * two))))).rgb, 1.0);
    }
    return sum.rgb / sum.a;
}

#endif
