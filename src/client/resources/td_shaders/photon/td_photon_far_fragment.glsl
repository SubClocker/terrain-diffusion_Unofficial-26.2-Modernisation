/*
 * The mod's own distant land into the pack's surface buffer (see td_photon_far_vertex): colour, what it is, slope, full
 * sky light. The game's ground covers it wherever there is some; near the edge of the drawn chunks it fades in by a
 * pattern of points. With TD_FAR_SEA it is the water's surface: the pack draws its own distant water where it finds it.
 */
#include "/include/global.glsl"

const int TD_FAR_LOOK = 0;          // (see there)

layout(location = 0) out vec4 td_far_surface;

/* RENDERTARGETS: 1 */

in vec3 td_far_scene;
#ifdef TD_FAR_SEA
uniform vec3 uFarSea;               // the water's colour (sRGB)
#else
in vec3 td_far_normal;
in vec2 td_far_cell;
flat in int td_far_column;
flat in vec4 td_far_one;
flat in int td_far_side;
#endif

uniform vec2 view_pixel_size;
uniform int frameCounter;
uniform sampler2D uFarColourTex;    // sRGB colour; what lies there (the pack's material number / 255)
uniform vec2 uFarJoin;              // where it begins to show and where all of it does (blocks from the eye)

#include "/include/misc/material_masks.glsl"
#include "/include/utility/dithering.glsl"
#include "/include/utility/encoding.glsl"

void main() {
#if defined(TAA) && defined(TAAU)
    // (outside the part of the buffers the pack draws into)
    if (any(greaterThan(gl_FragCoord.xy * view_pixel_size, vec2(taau_render_scale)))) discard;
#endif
    float shown = smoothstep(uFarJoin.x, uFarJoin.y, length(td_far_scene.xz));
    if (interleaved_gradient_noise(gl_FragCoord.xy, frameCounter) >= shown) discard;

#ifdef TD_FAR_SEA
    vec3 colour = uFarSea, normal = vec3(0.0, 1.0, 0.0);
    float lies = float(MATERIAL_WATER) / 255.0;
#else
    vec3 colour, normal;
    float lies;
    if (TD_FAR_LOOK == 1) {
        if (td_far_one.a < 0.0) discard;
        colour = td_far_one.rgb;
        lies = td_far_one.a;
        normal = td_far_side == 0 ? vec3(0.0, 1.0, 0.0) : td_far_side == 1 ? vec3(1.0, 0.0, 0.0) : td_far_side == 2 ? vec3(-1.0, 0.0, 0.0)
            : vec3(0.0, 0.0, td_far_side == 3 ? 1.0 : -1.0);
    } else {
    // the colour between the four corners around, what lies there from the nearest one
    ivec2 c = ivec2(floor(td_far_cell)) + ivec2(td_far_column, 0);
    vec2 f = fract(td_far_cell);
    colour = mix(
        mix(texelFetch(uFarColourTex, c, 0).rgb, texelFetch(uFarColourTex, c + ivec2(1, 0), 0).rgb, f.x),
        mix(texelFetch(uFarColourTex, c + ivec2(0, 1), 0).rgb, texelFetch(uFarColourTex, c + ivec2(1, 1), 0).rgb, f.x), f.y);
    lies = texelFetch(uFarColourTex, ivec2(floor(td_far_cell + 0.5)) + ivec2(td_far_column, 0), 0).a;
    normal = normalize(td_far_normal);
    }
#endif

    td_far_surface = vec4(
        pack_unorm_2x8(colour.rg),
        pack_unorm_2x8(vec2(colour.b, lies)),
        pack_unorm_2x8(encode_unit_vector(normal)),
        pack_unorm_2x8(vec2(0.0, 1.0)));
}
