#if !defined INCLUDE_TD_PHOTON_FAR_AIR
#define INCLUDE_TD_PHOTON_FAR_AIR

// For programs that have the pack's sky map (colortex4).
#include "/include/sky/projection.glsl"

// The colour of that haze: the pack's sky with its clouds just over the horizon, over some 25 degrees to both sides, the
// middle counting most (over fewer the single clouds stood in it as upright stripes).
vec3 td_far_air(vec3 direction) {
    vec4 sum = vec4(0.0);
    for (int k = -6; k <= 6; k++) {
        float turn = atan(direction.z, direction.x) + 0.07 * float(k);
        sum += exp(-0.055 * float(k * k)) * vec4(texture(colortex4, project_sky(normalize(vec3(cos(turn), 0.05, sin(turn))))).rgb, 1.0);
    }
    return sum.rgb / sum.a;
}

#endif
