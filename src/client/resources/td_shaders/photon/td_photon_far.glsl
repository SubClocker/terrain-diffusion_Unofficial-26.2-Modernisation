#if !defined INCLUDE_TD_PHOTON_FAR
#define INCLUDE_TD_PHOTON_FAR

/*
 * The mod's own distant view (client/far/FarView) as a far-land mod of this pack: the names the pack's programs ask for
 * (misc/lod_mod_support). Its depth lies in a texture of its own; near plane, far plane and matrices are the mod's.
 */

uniform sampler2D colortex15;

uniform sampler2D uFarDepthTex;     // the ground, and from the pack's translucent stage on the sea over it
uniform sampler2D uFarSolidTex;     // the ground alone
uniform mat4 uFarProjection;
uniform mat4 uFarProjectionInv;
uniform mat4 uFarProjectionPrev;
uniform int uFarDistance;

#include "/include/td/td_photon_far_haze.glsl"

float combined_near = near;
float combined_far = float(uFarDistance);

// The picture's projection with other planes, and its inverse.
mat4 td_far_matrix(mat4 m, float n, float f) {
    m[2][2] = (f + n) / (n - f);
    m[3][2] = 2.0 * f * n / (n - f);
    return m;
}
mat4 td_far_inverse(mat4 m, float n, float f) {
    m[2][3] = (n - f) / (2.0 * f * n);
    m[3][3] = (f + n) / (2.0 * f * n);
    return m;
}

mat4 combined_projection_matrix = td_far_matrix(gbufferProjection, combined_near, combined_far);
mat4 combined_projection_matrix_inverse = td_far_inverse(gbufferProjectionInverse, combined_near, combined_far);

#define combined_depth_tex colortex15
#define lod_depth_tex uFarDepthTex
#define lod_depth_tex_solid uFarSolidTex
#define lod_depth_tex_shading uFarDepthTex
#define lod_depth_tex_scale taau_render_scale
#define lod_projection_matrix uFarProjection
#define lod_projection_matrix_inverse uFarProjectionInv
#define lod_previous_projection_matrix uFarProjectionPrev
#define lod_render_distance uFarDistance

#endif
