/*
 * The mod's own distant land (client/far/FarView), drawn by the mod itself with this program (client/far/FarIris): a
 * grid of corners without vertex data, each reading its height and colour from the ring's part of two textures. Only
 * what every profile of the language has may be used here: the text is compiled as it stands.
 */
#include "/include/global.glsl"

out vec3 td_far_scene;
out vec3 td_far_normal;
out vec4 td_far_colour;

uniform mat4 gbufferModelView;
uniform mat4 uFarProjection;
uniform vec2 taa_offset;

uniform sampler2D uFarHeightTex;    // blocks over the sea
uniform sampler2D uFarColourTex;    // sRGB colour; what lies there (the pack's material number / 255)
uniform vec4 uFarRing;              // the ring's first corner from the eye (x, z), blocks a cell, its first column in the textures
uniform vec4 uFarFrame;             // the sea's height from the eye; cells a side; depth of the screen: z * this + w * that

const int TD_FAR_PATCH = 64;        // cells a side of the patch drawn again and again (FarIris.PATCH)

float td_far_height(ivec2 c) {
    c = clamp(c, ivec2(0), ivec2(int(uFarFrame.y)));
    return texelFetch(uFarHeightTex, c + ivec2(int(uFarRing.w), 0), 0).x;
}

void main() {
    int across = int(uFarFrame.y) / TD_FAR_PATCH;
    ivec2 c = ivec2(gl_VertexID % (TD_FAR_PATCH + 1), gl_VertexID / (TD_FAR_PATCH + 1))
        + TD_FAR_PATCH * ivec2(gl_InstanceID % across, gl_InstanceID / across);

    vec2 slope = vec2(td_far_height(c + ivec2(1, 0)) - td_far_height(c - ivec2(1, 0)),
                      td_far_height(c + ivec2(0, 1)) - td_far_height(c - ivec2(0, 1))) / (2.0 * uFarRing.z);
    td_far_normal = normalize(vec3(-slope.x, 1.0, -slope.y));
    td_far_colour = texelFetch(uFarColourTex, c + ivec2(int(uFarRing.w), 0), 0);
    td_far_scene = vec3(uFarRing.x + uFarRing.z * float(c.x), uFarFrame.x + td_far_height(c), uFarRing.y + uFarRing.z * float(c.y));

    vec4 clip = uFarProjection * vec4((gbufferModelView * vec4(td_sink(td_far_scene), 1.0)).xyz, 1.0);
#if defined TAA && defined TAAU
    clip.xy = clip.xy * taau_render_scale + clip.w * (taau_render_scale - 1.0);
    clip.xy += taa_offset * clip.w;
#elif defined TAA
    clip.xy += taa_offset * clip.w * 0.66;
#endif
    clip.z = clip.z * uFarFrame.z + clip.w * uFarFrame.w;
    gl_Position = clip;
}
