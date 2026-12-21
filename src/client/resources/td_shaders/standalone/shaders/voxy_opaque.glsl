/*
    Voxy's level-of-detail terrain (Terrain Diffusion Weather, standalone). Voxy (0.2.19+) reads
    voxy.json and appends this to its own fragment shader, which calls voxy_emitFragment for every
    LOD fragment; the uniforms and samplers voxy.json lists are declared by Voxy (a uniform block
    and bound samplers), not here.

    The fragment knows its block colour, face and lightmap but not where it lies in the world, so
    it leaves what dh_terrain needs for the rest: the colour under the lightmap (colortex0) and the
    sun's and the sky's share of the light (colortex4); composite1 dims the sun's share under the
    clouds, darkens it under storms and fades it into the haze at the edge of the world, as
    dh_terrain does for Distant Horizons.
*/

layout(location = 0) out vec4 tdVxColor;
layout(location = 1) out vec4 tdVxSunShare;   // the direct light's share and the sky's reach

void voxy_emitFragment(VoxyFragmentParameters parameters) {
    vec3 albedo = parameters.sampledColour.rgb * parameters.tinting.rgb;
    // the face's normal (face: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east)
    uint axis = parameters.face >> 1;
    vec3 normal = vec3(float(axis == 2u), float(axis == 0u), float(axis == 1u))
                * (float(parameters.face & 1u) * 2.0 - 1.0);
    // lightMap is the lightmap texture's coordinate, as vanilla's lmcoord ((level + 0.5) / 16)
    vec3 light = textureLod(lightmap, parameters.lightMap, 0.0).rgb;
    float sky = clamp((parameters.lightMap.y * 16.0 - 0.5) / 15.0, 0.0, 1.0);
    float sunFacing = clamp(dot(normal, td_vx_light_dir) * 1.5, 0.0, 1.0);
    tdVxColor = vec4(albedo * light, 1.0);
    tdVxSunShare = vec4(sunFacing, sky * sky, 0.0, 1.0);
}
