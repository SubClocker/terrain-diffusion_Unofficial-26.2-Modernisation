/*
    Voxy's translucent LODs (water, glass, ice), blended over its terrain (voxy.json: colortex0
    with the source's alpha); lit afterwards by composite1 like the rest of Voxy's terrain, see
    voxy_opaque.glsl.
*/

layout(location = 0) out vec4 tdVxColor;
layout(location = 1) out vec4 tdVxSunShare;

void voxy_emitFragment(VoxyFragmentParameters parameters) {
    vec4 albedo = parameters.sampledColour * parameters.tinting;
    uint axis = parameters.face >> 1;
    vec3 normal = vec3(float(axis == 2u), float(axis == 0u), float(axis == 1u))
                * (float(parameters.face & 1u) * 2.0 - 1.0);
    vec3 light = textureLod(lightmap, parameters.lightMap, 0.0).rgb;
    float sky = clamp((parameters.lightMap.y * 16.0 - 0.5) / 15.0, 0.0, 1.0);
    float sunFacing = clamp(dot(normal, td_vx_light_dir) * 1.5, 0.0, 1.0);
    tdVxColor = vec4(albedo.rgb * light, albedo.a);
    tdVxSunShare = vec4(sunFacing, sky * sky, 0.0, 1.0);
}
