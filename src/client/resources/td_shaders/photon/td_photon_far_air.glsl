#if !defined INCLUDE_TD_PHOTON_FAR_AIR
#define INCLUDE_TD_PHOTON_FAR_AIR

// For programs that have the pack's sky map (colortex4).
#include "/include/sky/projection.glsl"

// The colour of that haze: the pack's sky with its clouds just over the horizon, over some 14 degrees to both sides.
vec3 td_far_air(vec3 direction) {
    vec3 sum = vec3(0.0);
    for (int k = -2; k <= 2; k++) {
        float turn = atan(direction.z, direction.x) + 0.06 * float(k);
        sum += texture(colortex4, project_sky(normalize(vec3(cos(turn), 0.05, sin(turn))))).rgb;
    }
    return 0.2 * sum;
}

#endif
