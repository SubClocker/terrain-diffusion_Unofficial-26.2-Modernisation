/*
 * The mod's own distant land (client/far/FarView), drawn by the mod itself with this program (client/far/FarIris): a
 * grid of corners without vertex data, each reading its height from the ring's part of a texture. Only what every profile
 * of the language has may be used here: the text is compiled as it stands. With TD_FAR_SEA it is the water: a sheet through the
 * same corners, under the ground where there is none.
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

uniform sampler2D uFarHeightTex;    // blocks over the sea: the ground, the water's surface; the rings side by side
uniform vec4 uFarRing[TD_FAR_RINGS];   // in cells of the innermost ring: a ring's first corner (x, z) from the corner before the eye, its cells' width; its first column in the textures
uniform vec3 uFarGrid;              // the innermost ring's cells: their width in blocks, the eye's place in its own (x, z)
uniform vec4 uFarFrame;             // the sea's height from the eye; cells a side; depth of the screen: z * this + w * that

uniform float uFarCurve;            // the real Earth's drop: at least this times the squared distance, whatever the setting

float td_far_height(ivec2 c, int column) {
#ifdef TD_FAR_SEA
    return texelFetch(uFarHeightTex, c + ivec2(column, 0), 0).y;
#else
    return texelFetch(uFarHeightTex, c + ivec2(column, 0), 0).x;
#endif
}

void main() {
    vec4 ring = uFarRing[td_far_patch.z];
    ivec2 c = ivec2(gl_VertexID % (TD_FAR_PATCH + 1), gl_VertexID / (TD_FAR_PATCH + 1)) + TD_FAR_PATCH * td_far_patch.xy;

    // On a ring's edge the next one out has every second corner only: the others lie down on their neighbours, so that both
    // draw the same lines there.
    int last = int(uFarFrame.y);
    if (c.y == 0 || c.y == last) c.x -= c.x & 1;
    if (c.x == 0 || c.x == last) c.y -= c.y & 1;

    float height = td_far_height(c, int(ring.w));
#ifndef TD_FAR_SEA
    td_far_column = int(ring.w);
    ivec2 a = max(c - 1, ivec2(0)), b = min(c + 1, ivec2(last));
    vec2 slope = vec2(td_far_height(ivec2(b.x, c.y), td_far_column) - td_far_height(ivec2(a.x, c.y), td_far_column),
                      td_far_height(ivec2(c.x, b.y), td_far_column) - td_far_height(ivec2(c.x, a.y), td_far_column)) / (vec2(b - a) * ring.z * uFarGrid.x);
    td_far_normal = normalize(vec3(-slope.x, 1.0, -slope.y));
    td_far_cell = vec2(c);
#endif
    // (whole numbers until the last step: a corner two rings share lies at the same place in both)
    vec2 at = (ring.xy + ring.z * vec2(c)) * uFarGrid.x - uFarGrid.yz;
    td_far_scene = vec3(at.x, uFarFrame.x + height, at.y);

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
