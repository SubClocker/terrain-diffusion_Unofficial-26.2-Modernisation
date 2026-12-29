#if !defined INCLUDE_TD_PHOTON_FAR_HAZE
#define INCLUDE_TD_PHOTON_FAR_HAZE

/*
 * Haze where the ground of the mod's own distant land is not made yet (client/far/FarGap): the land in front of such a place
 * takes on the colour of the air there more and more, as far mountains do, the last of it goes in a pattern of points, and
 * nothing behind it is drawn. What is left is the sky, and there the pack's own horizon goes on downwards.
 */

// 1 / distance (blocks) from the eye to the nearest missing ground, by direction, 0 where there is none: 64 of them, atan(z, x) = 2 pi k / 64
uniform mat4 uFarGap0;
uniform mat4 uFarGap1;
uniform mat4 uFarGap2;
uniform mat4 uFarGap3;
uniform float uFarHorizon;          // from the eye to the horizon of the sea (blocks)

float td_far_gap_of(int k) {
    k &= 63;
    int c = (k >> 2) & 3, r = k & 3;
    return k < 32 ? (k < 16 ? uFarGap0[c][r] : uFarGap1[c][r]) : (k < 48 ? uFarGap2[c][r] : uFarGap3[c][r]);
}

float td_far_gap(vec2 at) {
    float a = atan(at.y, at.x) * (64.0 / 6.28318530718), k = floor(a);
    return mix(td_far_gap_of(int(k)), td_far_gap_of(int(k) + 1), a - k);
}

// How much of what lies at a place (x, z from the eye) is still drawn. (FarGap.FADE)
float td_far_seen(vec2 at) {
    return 1.0 - smoothstep(0.9, 1.0, length(at) * td_far_gap(at));
}

// How much of its colour is that of the air: from half the way to the gap on, all of it where the points begin. (FarGap.DIM)
float td_far_dim(vec2 at) {
    return smoothstep(0.5, 0.92, length(at) * td_far_gap(at));
}

// How much of the sky in a direction is haze: all of it under the horizon, less and less up to 4 degrees over it.
float td_far_haze(vec3 direction) {
    float gap = td_far_gap(direction.xz) * uFarHorizon;   // (a gap beyond the horizon is not seen)
    return smoothstep(0.7, 1.4, gap) * (1.0 - smoothstep(0.0, 0.07, direction.y));
}

#endif
