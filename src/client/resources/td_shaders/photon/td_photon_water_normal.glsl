/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Photon's water normal and parallax, with the regional weather's waves on still overworld water
    (td_photon_waves.glsl); Photon's own (renamed td_photon_*) everywhere else. The patched call sites hand
    over the exact scene position, the tangent frame, the pixel's footprint and the water's depth
    (td_wave_context); without them (another caller) they are estimated.
*/
#include "/include/td/td_photon_water_colour.glsl"
#include "/include/td/td_photon_waves.glsl"
#include "/include/td/td_photon_river.glsl"

TdWaveState td_wave_state;
bool td_wave_state_ready = false;
float td_wave_skylight = 1.0;
float td_wave_air = 0.0;          // bubbles in the water, 0..1
float td_wave_foam_light = 1.0;   // how bright the foam is here
float td_wave_shortest = 0.0;     // (blocks) waves shorter than 2 x this are left out, whole from 4 x on; 0: all the pixel can show

/*
    Caustics. Light is focused within a metre or so by ripples of a few centimetres, by longer waves deeper down. At the
    5 m Photon carries it the rays bent by ripples have crossed many times and light the bed evenly, but for the soft net
    the waves of half a metre and more draw: only those are asked for here.
*/
const float TD_CAUSTICS_SHORTEST = 0.25;

// How much light falls where the rays of a texel land (1 = as much as through a flat surface): its area over the one they
// cover. dx, dy: the texel's sides; bx, by: how the shift of the rays changes along them. The lines are blunted, as the
// sun's width and the ripples left out do.
float td_wave_caustics(vec2 dx, vec2 dy, vec2 bx, vec2 by) {
    float flat_area = dx.x * dy.y - dx.y * dy.x;
    if (abs(flat_area) < 1e-9) return 1.0;
    vec2 nx = dx + bx, ny = dy + by;
    return 1.3 / (abs((nx.x * ny.y - nx.y * ny.x) / flat_area) + 0.3);
}

bool td_wave_applies(vec3 flat_normal, bool flowing_water) {
    return td_waves_on() && !flowing_water && abs(flat_normal.y) > 0.99;
}

void td_wave_context(vec3 scene_pos, mat3 tbn, float footprint, float depth_blocks, float skylight) {
    td_wave_context(scene_pos, tbn, footprint, depth_blocks);
    td_wave_skylight = skylight;
    td_wave_state_ready = false;
    td_wave_air = 0.0;
    td_wave_foam_light = 1.0;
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
    TdSea sea = td_wave_in_lee(td_wave_sea(td_wave_world(td_wave_scene.xz), td_wave_surface_y()), td_open_water(td_wave_scene.xz));
    td_wave_state = td_wave_prepare_sea(sea, td_wave_scene.xz, td_wave_depth, td_wave_skylight, td_wave_footprint, true);
    td_wave_state_ready = true;
}

vec2 get_water_parallax_coord(
    vec3 tangent_dir,
    vec2 coord,
    vec2 flow_dir,
    bool flowing_water
) {
    vec3 dir = td_wave_tbn * tangent_dir;   // view direction in the world
    // (the surf's mesh has the long waves in its shape; at its border, where it lies flat, it must look like the sea beside)
    float keep = 1.0;
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    if (td_surf_on()) {
        keep = td_surf1.w == 0.0 ? clamp(1.0 - 4.0 * td_surf0.w, 0.0, 1.0) : 0.0;
        if (keep <= 0.0) return coord;
    }
#endif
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
    float heaves = 1.0 - td_surf_cover(td_wave_scene.xz);
    for (int i = 0; i < 4; i++) {
        float h = td_wave_height(td_wave_state, p0 + o, 16, 4.0 * f, 1e9) * WATER_WAVE_STRENGTH;
#ifdef WATER_DISPLACEMENT
        if (heaves > 0.0) h -= heaves * td_wave_heave_of(td_wave_state, p0 + o, td_wave_scene, surface_y);
#endif
        vec2 next = h / dir.y * dir.xz;
        o = mix(o, next, 0.75);
        float l = length(o);
        if (l > 2.0) o *= 2.0 / l;
    }
    o *= fade * keep;
    td_wave_offset = o;
    return coord - (vec3(o.x, 0.0, o.y) * td_wave_tbn).xy;
}

void td_wave_footprint_ensure() {
    if (td_wave_footprint > 0.0) return;
    vec3 v = td_wave_scene;
    float d = length(v);
    td_wave_footprint = d * 0.0015 / max(abs(v.y) / max(d, 1e-3), 0.002);
}

/*
    Slopes of the wind's own ripples on running water. They ride on the current (the Doppler shift: phase in the
    water's frame, two copies half a cycle apart like the boils), and against it they are held up and steepen
    (Longuet-Higgins and Stewart 1961; Peregrine 1976): with r the current along a wave over its own speed,
    c / c0 = s = (1 + (1 + 4 r)^(1/2)) / 2 and a / a0 = (s (s + 2 r))^(-1/2), until at r = -1/4 it stands still and breaks.
*/
vec2 td_river_wind(TdWaveState st, vec2 p, vec2 flow, float footprint, out float mss) {
    mss = 0.0;
    if (st.calm) return vec2(0.0);
    float mpb = td_wave_mpb(), f = max(footprint, 1e-4);
    float ph = fract(uRiverBox.w), ph2 = fract(uRiverBox.w + 0.5);
    float w1 = 1.0 - abs(2.0 * ph - 1.0), w2 = 1.0 - w1, norm = 1.0 / sqrt(w1 * w1 + w2 * w2);
    vec2 p1 = p - flow * ((ph - 0.5) * TD_RIVER_CYCLE), p2 = p - flow * ((ph2 - 0.5) * TD_RIVER_CYCLE);
    vec2 grad = vec2(0.0);
    int n = td_wave_sea_count(), nr = td_wave_ripple_count(), base = int(uWaveSets.x);
    for (int i = 0; i < n + nr; i++) {
        bool ripple = i >= n;
        int at = ripple ? base + i - n : i;
        vec4 m = td_wave_m(at);
        if (m.y < 2.0 * f) { if (ripple) break; i = n - 1; continue; }
        if (m.y > 4.0) continue;   // (a river's fetch raises no longer ones)
        vec4 k = td_wave_k(at);
        float kl = length(k.xy);
        if (kl < 1e-6) continue;
        vec2 d = k.xy / kl;
        float a = ripple ? td_wave_amp_ripple(st, k, d, m, mpb) : td_wave_amp_sea(st, k, d, m, mpb).x;
        float r = dot(flow, d) * kl / max(k.w, 1e-3);
        if (r <= -0.249) continue;
        float s = 0.5 + 0.5 * sqrt(1.0 + 4.0 * r);
        a *= min(1.0 / sqrt(max(s * (s + 2.0 * r), 0.2)), 2.2) * smoothstep(-0.249, -0.20, r) * smoothstep(2.0 * f, 4.0 * f, m.y);
        float ka = kl * a;
        grad += ka * d * ((w1 * cos(dot(k.xy, p1) + k.z) + w2 * cos(dot(k.xy, p2) + k.z)) * norm);
        mss += 0.5 * ka * ka;
    }
    return grad;
}

// Running water: its own ripples, boils, standing waves and white water (td_photon_river.glsl), and the wind's.
vec3 td_river_water_normal(TdRiver river, vec3 flat_normal, float skylight) {
    td_wave_footprint_ensure();
    float foam, light;
    vec2 relief;
    float shortest = max(td_wave_footprint, td_wave_shortest);
    vec2 grad = td_river_surface(river, td_wave_scene.xz, shortest, foam, relief, light);
    td_wave_ensure(td_wave_scene + cameraPosition, skylight);
    float mss;
    vec2 wind = td_river_wind(td_wave_state, td_wave_p(td_wave_scene.xz), river.flow, shortest, mss);
    grad = (grad + wind * (1.0 - 0.7 * foam)) * WATER_WAVE_STRENGTH + relief;
    vec3 n = flat_normal * sign(flat_normal.y);
    n = normalize(vec3(n.x / max(n.y, 0.3) - grad.x, 1.0, n.z / max(n.y, 0.3) - grad.y));
    n = normalize(mix(vec3(0.0, 1.0, 0.0), n, river.on));
    td_wave_foam = foam * river.on * clamp(uWaveCtl.x, 0.0, 1.0);
    td_wave_foam_light = light;
    td_wave_air = clamp(1.3 * river.white + td_river_air, 0.0, 1.0) * river.on;
    td_wave_roughness = sqrt(0.002 * 0.002 + 0.004 * smoothstep(0.1, 0.6, td_wave_footprint) * min(length(river.flow), 4.0));
    if (flat_normal.y < 0.0) n = -n;
    return n * td_wave_tbn;
}

#if defined PROGRAM_GBUFFERS_WATER && defined fsh
// The surf mesh: its own shape, the sea's ripples on it, its foam.
vec3 td_surf_water_normal(vec3 world_pos, vec3 flat_normal, float skylight) {
    vec3 n0 = normalize(td_surf_normal);
    if (dot(n0, td_wave_scene) > 0.0) n0 = -n0;   // (seen from under water)
    td_wave_footprint_ensure();
    if (td_surf1.w > 0.5) {
        td_wave_foam = 1.0;
        td_wave_foam_light = 1.05;
        td_wave_roughness = 0.6;
        return n0 * td_wave_tbn;
    }
    td_wave_ensure(world_pos, 1.0);
    // the long waves are the mesh's own: what is left are the short ones
    TdWaveState st = td_wave_state;
    float keep = clamp(1.0 - 4.0 * td_surf0.w, 0.0, 1.0);
    st.norm_ws *= mix(0.06, 1.0, keep);
    st.norm_sw *= keep;
    TdWaveSurface s = td_wave_surface(st, td_wave_p(td_wave_scene.xz + td_wave_offset + td_surf_warp(td_wave_scene.xz) * (1.0 - keep)), td_wave_footprint);
    vec2 g = -s.normal.xz / max(s.normal.y, 0.2);
    g = mix(g, 0.62 * g + td_surf_ripples(td_wave_scene.xz, 0.75 * sqrt(s.mss), td_wave_footprint), 1.0 - keep);
    // (the wave's face is stretched smooth as it stands up)
    g *= 1.0 - 0.65 * smoothstep(0.10, 0.45, 1.0 - n0.y);
    vec2 relief;
    float light;
    float foam = td_surf_foam(td_wave_scene.xz, td_wave_footprint, relief, light) * clamp(uWaveCtl.x, 0.0, 1.0);
    // (towards its border the sheet takes on the open sea's whitecaps)
    float caps = keep > 0.0 ? keep * td_wave_foam_cover(st, s, td_wave_p(td_wave_scene.xz + td_wave_offset), td_wave_world(td_wave_scene.xz + td_wave_offset)) : 0.0;
    if (caps > 0.004) {
        vec2 rough;
        float bright, white = max(td_foam(td_wave_scene.xz + td_wave_offset, caps, td_wave_footprint, rough, bright), caps * caps);
        relief = mix(relief, rough, white / max(white + foam, 1e-3));
        light = mix(light, bright, white / max(white + foam, 1e-3));
        foam = max(foam, white);
    }
    g = mix(g, g * 0.3, foam) - relief;
    // the slopes laid onto the mesh's surface
    vec3 t = normalize(vec3(n0.y, -n0.x, 0.0) + vec3(1e-4, 0.0, 0.0)), b = normalize(cross(t, n0));
    vec3 n = normalize(n0 - t * g.x * sign(t.x + 1e-5) - b * g.y * sign(b.z + 1e-5));
    n = td_surf_streaks(n, n0, td_wave_footprint);
    // no facet that is seen turns away from the viewer
    vec3 v = normalize(td_wave_scene);
    n = normalize(n - v * max(dot(n, v) + 0.04, 0.0));
    td_wave_foam = foam;
    td_wave_foam_light = light;
    td_wave_air = td_surf0.y;
    float u = length(st.sea.u10);
    float mss_total = (0.003 + 5.12e-3 * u) * st.onset * WATER_WAVE_STRENGTH * WATER_WAVE_STRENGTH;
    td_wave_roughness = sqrt(0.002 * 0.002 + max(mss_total - s.mss, 0.0));
    return n * td_wave_tbn;
}
#endif

// The back of a wave that slopes away from the eye is hidden by its crest: what is seen in its place just grazes it. (Without
// this it is lit from behind, a black slit on the far sea when the waves are high.)
vec3 td_wave_seen(vec3 n) {
    vec3 v = normalize(td_wave_scene);
    float d = -dot(n, v);
    return normalize(n - v * (0.5 * (sqrt(d * d + 0.0036) - d)));
}

vec3 get_water_normal(
    vec3 world_pos,
    vec3 flat_normal,
    vec2 coord,
    vec2 flow_dir,
    float skylight,
    bool flowing_water
) {
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    // (where the sheet carries no wave of its own it is the sea itself, drawn as the blocks beside it)
    if (td_surf_on() && (td_surf0.w > 0.001 || td_surf1.w != 0.0)) return td_surf_water_normal(world_pos, flat_normal, skylight);
#endif
    if (td_waves_on() && td_wave_has_context && abs(flat_normal.y) > 0.5) {
        TdRiver river = td_river(td_wave_scene.xz);
        if (river.on > 0.0) return td_river_water_normal(river, flat_normal, skylight);
    }
    if (!td_wave_applies(flat_normal, flowing_water)) {
        return td_photon_get_water_normal(world_pos, flat_normal, coord, flow_dir, skylight, flowing_water);
    }
    td_wave_ensure(world_pos, skylight);
    vec2 xz = td_wave_scene.xz + td_wave_offset;
    TdWaveSurface s = td_wave_surface(td_wave_state, td_wave_p(xz), max(td_wave_footprint, td_wave_shortest));
    vec3 n = flat_normal.y < 0.0 ? -s.normal : s.normal;
    float cover = td_wave_foam_cover(td_wave_state, s, td_wave_p(xz), td_wave_world(xz));
    // (the pattern of the foam: threads and holes where it is thin)
    vec2 relief;
    td_wave_foam = cover > 0.004 ? max(td_foam(xz, cover, td_wave_footprint, relief, td_wave_foam_light), cover * cover) : 0.0;
    if (td_wave_foam > 0.0) n = normalize(n - vec3(relief.x, 0.0, relief.y) * td_wave_foam * sign(n.y));
    n = td_wave_seen(n);
    td_wave_air = clamp(1.5 * cover, 0.0, 1.0);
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
    // water full of bubbles sends light back, pale green
    float air = td_wave_air * (1.0 - foam);
    material.albedo = mix(material.albedo, TD_AERATED, 0.75 * air);
    alpha = mix(alpha, 0.75, 0.75 * air);
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    // the ground the straight view misses, as Photon would show it through this water (its opacity is that of red light);
    // the ground lies flat to the light, however steep the water over it stands
    float lies = (max(light_dir.y, 0.0) + 0.3) / (max(dot(normalize(td_surf_normal), light_dir), 0.0) + 0.3);
    material.albedo = mix(material.albedo, td_surf_ground() * clamp(lies, 0.6, 1.7), td_surf_missed * (1.0 - 0.75 * air));
    float sandy = td_surf_turbid();
    material.albedo = mix(material.albedo, TD_SANDY, sandy);
    alpha = max(alpha, max(sandy, td_surf_missed));
#endif
    // (dense fresh foam sends back some 0.55 of the light, Whitlock and others 1982; dry sand 0.4, but the game's 0.62:
    // foam keeps the same step above it)
    material.albedo = mix(material.albedo, vec3(0.69, 0.705, 0.71) * td_wave_foam_light, foam);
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
