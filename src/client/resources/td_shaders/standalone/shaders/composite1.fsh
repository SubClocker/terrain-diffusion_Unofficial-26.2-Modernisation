#version 330 compatibility

/*
    Lays the half-resolution clouds from composite over the scene, smoothed over 3 x 3 of their
    texels; texels that see something at another distance (a tree in front of a cloud, the sky
    beside a hill) count for little, so edges stay sharp. The clouds' shadow, smoothed the same
    way, takes the direct light's share (colortex4, from the terrain) away from the scene first.

    Voxy's terrain is lit here rather than where it is drawn (its programs, voxy_opaque.glsl and
    voxy_translucent.glsl, see only a fragment, not where it lies in the world): they leave the
    block colour under the lightmap in colortex0 and the sun's and the sky's share in colortex4,
    and this pass gives them the light Distant Horizons' terrain gets in dh_terrain (the sun's share
    dimmed by the clouds, the darker sky under storms) and the haze towards the edge of the world.
*/

#define TD_NO_CLOUD_DRAWING
#define TD_NO_CLOUD_SHADOW
#include "/include/td/td_weather.glsl"
#include "/lib/depth.glsl"

uniform sampler2D colortex0;
uniform sampler2D colortex1;
uniform sampler2D colortex2;
uniform sampler2D colortex4;
uniform float viewWidth;
uniform float viewHeight;
uniform float far;
uniform vec3 fogColor;
uniform mat4 gbufferModelViewInverse;
uniform vec3 shadowLightPosition;

in vec2 texcoord;

/* RENDERTARGETS: 0 */
layout(location = 0) out vec4 color;

void main() {
    vec3 scene = texture(colortex0, texcoord).rgb;
    vec3 viewPos;
    float here;
    int hit = td_scene_hit(texcoord, viewPos, here);
    bool voxy = hit == TD_HIT_VOXY;
    if (!td_active() && !voxy) {
        color = vec4(scene, 1.0);
        return;
    }
    if (here < 0.0) here = 1e6;

    vec4 clouds = vec4(0.0, 0.0, 0.0, 1.0);
    float shadow = 1.0;
    if (td_active()) {
        vec2 size = floor(vec2(viewWidth, viewHeight) * 0.5);
        vec2 p = texcoord * size - 0.5;
        ivec2 centre = ivec2(floor(p + 0.5));
        vec4 sum = vec4(0.0);
        float weights = 0.0, shade = 0.0;
        vec3 v;
        for (int y = -1; y <= 1; y++) {
            for (int x = -1; x <= 1; x++) {
                ivec2 k = clamp(centre + ivec2(x, y), ivec2(0), ivec2(size) - 1);
                vec2 off = vec2(k) - p;
                float w = exp(-dot(off, off) * 0.9);
                float there = td_scene_distance((vec2(k) + 0.5) / size, v);
                if (there < 0.0) there = 1e6;
                w *= exp(-abs(there - here) / (0.04 * min(here, there) + 1.0));
                sum += texelFetch(colortex1, k, 0) * w;
                shade += texelFetch(colortex2, k, 0).r * w;
                weights += w;
            }
        }
        clouds = weights > 1e-4 ? sum / weights : texture(colortex1, texcoord);
        shadow = weights > 1e-4 ? shade / weights : texture(colortex2, texcoord).r;
    }

    if (voxy) {
        // Voxy's terrain: as dh_terrain lights Distant Horizons' (the clouds' shadow from composite
        // with detailed cloud shadows, else the cheaper one from the weather grid, here per pixel)
        vec2 share = texture(colortex4, texcoord).rg;
        float cloudLight = 1.0, ambientDim = 1.0;
        if (td_active()) {
            vec3 world = td_world_pos(td_raise((gbufferModelViewInverse * vec4(viewPos, 1.0)).xyz));
            vec3 lightDir = normalize(mat3(gbufferModelViewInverse) * shadowLightPosition);
            cloudLight = td_cloud_shadows() ? shadow : td_sun_transmittance_fast(world, lightDir);
            ambientDim = td_ambient_dim(world.xz);
        }
        scene *= mix(1.0, mix(0.6, 1.0, share.r * cloudLight) * ambientDim, share.g);
        float horizon = max(uDhRenderDistanceBlocks, far);
        scene = mix(scene, fogColor, smoothstep(0.55 * horizon, horizon, here));
    } else if (td_cloud_shadows()) {
        // the cloud shadow: of the light the terrain got (0.6 of it without the sun, all with it,
        // where the sky reaches), the sun's share is dimmed
        vec2 share = texture(colortex4, texcoord).rg;
        float got = 0.6 + 0.4 * share.r;
        scene *= mix(1.0, (0.6 + 0.4 * share.r * shadow) / got, share.g);
    }
    vec3 lit = scene * clouds.a + clouds.rgb;
    // sunlit cloud tops roll off softly instead of clipping to flat white (the scene alone is untouched)
    vec3 soft = mix(lit, 0.8 + 0.2 * (1.0 - exp(-(lit - 0.8) / 0.2)), step(0.8, lit));
    color = vec4(mix(lit, soft, 1.0 - clouds.a), 1.0);
}
