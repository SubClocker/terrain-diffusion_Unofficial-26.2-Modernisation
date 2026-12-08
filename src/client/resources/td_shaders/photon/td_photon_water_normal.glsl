/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Photon's water normal and parallax, with the regional weather's waves on still overworld water
    (td_photon_waves.glsl); Photon's own (renamed td_photon_*) everywhere else. The patched call sites hand
    over the exact scene position, the tangent frame, the pixel's footprint and the water's depth
    (td_wave_context); without them (another caller) they are estimated.
*/
#include "/include/td/td_photon_waves.glsl"

TdWaveState td_wave_state;
bool td_wave_state_ready = false;
float td_wave_skylight = 1.0;

bool td_wave_applies(vec3 flat_normal, bool flowing_water) {
    return td_waves_on() && !flowing_water && abs(flat_normal.y) > 0.99;
}

void td_wave_context(vec3 scene_pos, mat3 tbn, float footprint, float depth_blocks, float skylight) {
    td_wave_context(scene_pos, tbn, footprint, depth_blocks);
    td_wave_skylight = skylight;
    td_wave_state_ready = false;
}

float td_wave_surface_y() {
    return float(cameraPositionInt.y) + cameraPositionFract.y + td_wave_scene.y;
}

// The sea at this pixel, once.
void td_wave_ensure(vec3 world_pos, float skylight) {
    if (td_wave_state_ready) return;
    if (!td_wave_has_context) {
        td_wave_scene = world_pos - cameraPosition;
        td_wave_tbn = mat3(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 0.0);
        td_wave_footprint = -1.0;
        td_wave_depth = -1.0;
        td_wave_skylight = skylight;
        td_wave_has_context = true;
    }
    if (td_wave_footprint <= 0.0) {
        // about a pixel at 1080p and Minecraft's field of view, stretched along the view on a flat surface by
        // 1 / sin of the grazing angle (down to 0.1 degree: distant water seen from near sea level)
        vec3 v = td_wave_scene;
        float d = length(v);
        td_wave_footprint = d * 0.0015 / max(abs(v.y) / max(d, 1e-3), 0.002);
    }
    td_wave_state = td_wave_prepare(td_wave_scene.xz, td_wave_surface_y(), td_wave_depth, td_wave_skylight, td_wave_footprint, true);
    td_wave_state_ready = true;
}

vec2 get_water_parallax_coord(
    vec3 tangent_dir,
    vec2 coord,
    vec2 flow_dir,
    bool flowing_water
) {
    vec3 dir = td_wave_tbn * tangent_dir;   // view direction in the world
    if (!td_waves_on() || flowing_water || !td_wave_has_context || abs(td_wave_tbn[2].y) < 0.99) {
        return td_photon_get_water_parallax_coord(tangent_dir, coord, flow_dir, flowing_water);
    }
    td_wave_offset = vec2(0.0);
    float fade = 1.0 - smoothstep(24.0, 32.0, length(td_wave_scene));
    if (dir.y > -0.05 || fade <= 0.0) return coord;
    td_wave_ensure(td_wave_scene + cameraPosition, td_wave_skylight);
    vec2 p0 = td_wave_p(td_wave_scene.xz);
    float f = max(td_wave_footprint, 1e-4);
    float surface_y = td_wave_surface_y();
    // where the view ray meets the waves: fixed-point iteration from the flat surface. With the surface heaved,
    // the heave (the longest waves) is already in the geometry: it is taken out
    vec2 o = vec2(0.0);
    for (int i = 0; i < 4; i++) {
        float h = td_wave_height(td_wave_state, p0 + o, 16, 4.0 * f, 1e9) * WATER_WAVE_STRENGTH;
#ifdef WATER_DISPLACEMENT
        h -= td_wave_heave_of(td_wave_state, p0 + o, td_wave_scene, surface_y);
#endif
        vec2 next = h / dir.y * dir.xz;
        o = mix(o, next, 0.75);
        float l = length(o);
        if (l > 2.0) o *= 2.0 / l;
    }
    o *= fade;
    td_wave_offset = o;
    return coord - (vec3(o.x, 0.0, o.y) * td_wave_tbn).xy;
}

vec3 get_water_normal(
    vec3 world_pos,
    vec3 flat_normal,
    vec2 coord,
    vec2 flow_dir,
    float skylight,
    bool flowing_water
) {
    if (!td_wave_applies(flat_normal, flowing_water)) {
        return td_photon_get_water_normal(world_pos, flat_normal, coord, flow_dir, skylight, flowing_water);
    }
    td_wave_ensure(world_pos, skylight);
    vec2 xz = td_wave_scene.xz + td_wave_offset;
    TdWaveSurface s = td_wave_surface(td_wave_state, td_wave_p(xz), td_wave_footprint);
    vec3 n = flat_normal.y < 0.0 ? -s.normal : s.normal;
    td_wave_foam = td_wave_foam_cover(td_wave_state, s, td_wave_p(xz), td_wave_world(xz));
    // the slopes of the waves left out: Cox & Munk's total for the wind, less what is drawn
    float u = length(td_wave_state.sea.u10);
    float mss_total = (0.003 + 5.12e-3 * u) * td_wave_state.onset * WATER_WAVE_STRENGTH * WATER_WAVE_STRENGTH;
    td_wave_roughness = sqrt(0.002 * 0.002 + max(mss_total - s.mss, 0.0));
    return n * td_wave_tbn;
}

#if defined INCLUDE_MISC_MATERIAL   // (programs that know Photon's materials)
// The water's material with the waves' unresolved roughness and foam (gbuffers_water).
void td_wave_material(inout Material material, inout float alpha) {
    if (td_wave_roughness < 0.0) return;
    float foam = td_wave_foam;
    material.roughness = mix(max(material.roughness, td_wave_roughness), 0.6, foam);
    material.albedo = mix(material.albedo, vec3(0.8), foam);
    alpha = mix(alpha, 1.0, foam);
}

// For the mirror reflections: Photon draws water's reflections sharp and fades them on rough
// materials; keep the sea's reflection (its glitter is in the highlight), fade it on foam. With rough reflections
// on (SSR_ROUGHNESS_SUPPORT and SPECULAR_MAPPING) Photon never fades water's: the foam's fade is applied here,
// as Photon's fade would for roughness 0.6.
void td_wave_reflection_material(inout Material material) {
    if (td_wave_roughness < 0.0) return;
    material.roughness = mix(min(material.roughness, 0.05), 0.6, td_wave_foam);
#if defined SSR_ROUGHNESS_SUPPORT && defined SPECULAR_MAPPING
    material.ssr_multiplier *= mix(1.0, 0.16, td_wave_foam);
    material.f0 *= mix(1.0, 0.64, td_wave_foam);
#endif
}

// Photon's distant (Distant Horizons, Voxy) water material with the waves' roughness.
Material td_wave_water_material(bool reflection) {
    Material m = water_material;
    if (td_wave_roughness >= 0.0) m.roughness = reflection ? 0.002 : max(m.roughness, td_wave_roughness);
    return m;
}
#endif
