/*
 * The mod's own distant land (client/far/FarView), drawn by the mod itself with this program (client/far/FarIris): a
 * grid of corners without vertex data, each reading its height from the ring's part of a texture. Only what every profile
 * of the language has may be used here: the text is compiled as it stands. With TD_FAR_SEA it is the sea: flat, one height.
 */
#include "/include/global.glsl"

const int TD_FAR_PATCH = 32;        // cells a side of the patch drawn again and again (FarRing.PATCH)
const int TD_FAR_RINGS = 7;         // (FarLand.RINGS)

layout(location = 0) in ivec3 td_far_patch;   // the patch's column and row, its ring

out vec3 td_far_scene;
#ifndef TD_FAR_SEA
out vec3 td_far_normal;
out vec2 td_far_cell;
flat out int td_far_column;
#endif

uniform mat4 gbufferModelView;
uniform mat4 uFarProjection;
uniform vec2 taa_offset;

uniform sampler2D uFarHeightTex;    // blocks over the sea; the rings side by side
uniform vec4 uFarRing[TD_FAR_RINGS];   // a ring's first corner from the eye (x, z), blocks a cell, its first column in the textures
uniform vec4 uFarFrame;             // the sea's height from the eye; cells a side; depth of the screen: z * this + w * that
const float TD_FAR_SEA_TOP = -1.0 / 9.0;   // (a block of water is an eighth of its height short, seen from above)

uniform float uFarCurve;            // the real Earth's drop: at least this times the squared distance, whatever the setting

float td_far_height(ivec2 c, int column) {
    c = clamp(c, ivec2(0), ivec2(int(uFarFrame.y)));
    return texelFetch(uFarHeightTex, c + ivec2(column, 0), 0).x;
}

void main() {
    vec4 ring = uFarRing[td_far_patch.z];
    ivec2 c = ivec2(gl_VertexID % (TD_FAR_PATCH + 1), gl_VertexID / (TD_FAR_PATCH + 1)) + TD_FAR_PATCH * td_far_patch.xy;

#ifdef TD_FAR_SEA
    float height = TD_FAR_SEA_TOP;
#else
    td_far_column = int(ring.w);
    float height = td_far_height(c, td_far_column);
    vec2 slope = vec2(td_far_height(c + ivec2(1, 0), td_far_column) - td_far_height(c - ivec2(1, 0), td_far_column),
                      td_far_height(c + ivec2(0, 1), td_far_column) - td_far_height(c - ivec2(0, 1), td_far_column)) / (2.0 * ring.z);
    td_far_normal = normalize(vec3(-slope.x, 1.0, -slope.y));
    td_far_cell = vec2(c);
#endif
    td_far_scene = vec3(ring.x + ring.z * float(c.x), uFarFrame.x + height, ring.y + ring.z * float(c.y));

    float drop = max(td_drop(td_far_scene.xz), uFarCurve * dot(td_far_scene.xz, td_far_scene.xz));
    vec4 clip = uFarProjection * vec4((gbufferModelView * vec4(td_far_scene - vec3(0.0, drop, 0.0), 1.0)).xyz, 1.0);
    // the pack draws into the lower left part of its buffers, and moves the picture by parts of a point from frame to frame
#ifdef TAA
#ifdef TAAU
    const float part = taau_render_scale, shake = 1.0;
#else
    const float part = 1.0, shake = 0.66;
#endif
    vec2 corner = vec2(-clip.w);
    clip.xy = corner + part * (clip.xy - corner) + shake * clip.w * taa_offset;
#endif
    clip.z = clip.z * uFarFrame.z + clip.w * uFarFrame.w;
    gl_Position = clip;
}
