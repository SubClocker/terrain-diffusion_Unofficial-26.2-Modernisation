/*
 * The mod's own distant land into the pack's surface buffer (see td_photon_far_vertex): colour, what it is, slope, full
 * sky light. The game's ground covers it wherever there is some; near the edge of the drawn chunks it fades in by a
 * pattern of points.
 */
#include "/include/global.glsl"

layout(location = 0) out vec4 td_far_surface;

/* RENDERTARGETS: 1 */

in vec3 td_far_scene;
in vec3 td_far_normal;
in vec4 td_far_colour;

uniform vec2 view_pixel_size;
uniform int frameCounter;
uniform vec2 uFarJoin;              // where it begins to show and where all of it does (blocks from the eye)

#include "/include/utility/dithering.glsl"
#include "/include/utility/encoding.glsl"

void main() {
#if defined TAA && defined TAAU
    vec2 coord = gl_FragCoord.xy * view_pixel_size / taau_render_scale;
    if (coord.x > 1.0 || coord.y > 1.0) discard;
#endif
    float shown = smoothstep(uFarJoin.x, uFarJoin.y, length(td_far_scene.xz));
    if (interleaved_gradient_noise(gl_FragCoord.xy, frameCounter) >= shown) discard;

    td_far_surface = vec4(
        pack_unorm_2x8(td_far_colour.rg),
        pack_unorm_2x8(td_far_colour.ba),
        pack_unorm_2x8(encode_unit_vector(normalize(td_far_normal))),
        pack_unorm_2x8(vec2(0.0, 1.0)));
}
