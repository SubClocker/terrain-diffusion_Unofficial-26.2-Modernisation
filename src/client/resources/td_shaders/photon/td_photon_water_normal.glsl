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
#include "/include/td/td_photon_fall.glsl"

TdWaveState td_wave_state;
bool td_wave_state_ready = false;
float td_wave_skylight = 1.0;
float td_wave_air = 0.0;          // bubbles in the water, 0..1
vec3 td_wave_seen = vec3(0.0);     // the normal the mirrored light sees (0: the surface's own)
float td_wave_foam_light = 1.0;   // how bright the foam is here
bool td_wave_falls = false;       // the side of falling water
float td_fall_film = 1.0;         // how much of what is behind it a gap between its threads hides
float td_fall_deep = 0.1;         // and how deep that water looks (blocks)
bool td_wave_applies(vec3 flat_normal, bool flowing_water) {
    return td_waves_on() && !flowing_water && abs(flat_normal.y) > 0.99;
}

void td_wave_context(vec3 scene_pos, mat3 tbn, float footprint, float depth_blocks, float skylight) {
    td_wave_context(scene_pos, tbn, footprint, depth_blocks);
    td_wave_skylight = skylight;
    td_wave_state_ready = false;
    td_wave_air = 0.0;
    td_wave_foam_light = 1.0;
    td_wave_seen = vec3(0.0);
    td_wave_falls = false;
}

float td_wave_surface_y() {
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    if (td_surf_on()) return uSeaLevelY;   // (a breaking wave stands far above the sea it belongs to)
#endif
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
    td_wave_state = td_wave_prepare_sea(sea, td_wave_scene.xz, td_wave_depth, td_wave_skylight);
    td_wave_state_ready = true;
}

/*
    How far (blocks) from the flat water's place the view ray meets the waves: hills of water that hide what lies behind them.
    From the highest crests down to the lowest troughs in equal steps of height, then once between the two last. Only the
    waves that make up the height count (the others are thousandths of it). A wave higher than the eye cannot be drawn on a
    surface that lies below it: seen from low over the water the relief is less.
    footprint: made smaller where the surface leans to the eye, larger where it leans away.
*/
vec2 td_wave_relief(TdWaveState st, vec3 dir, inout float footprint) {
    int steps = int(uWaveSets.z) + 2;
    if (st.calm || steps < 3) return vec2(0.0);
    float mpb = td_wave_mpb(), all = 0.0;
    for (int b = 0; b < TD_BANDS; b++) { float sd = td_wave_sd(st, b, mpb); all += sd * sd; }
    float top = 2.6 * sqrt(all) * WATER_WAVE_STRENGTH;
    if (top < 0.02) return vec2(0.0);
    // the water's rest: the geometry may be heaved
    float rest = abs(td_wave_surface_y() - uSeaLevelY) < 1.5 ? uSeaLevelY - 0.111 - float(cameraPositionInt.y) - cameraPositionFract.y : td_wave_scene.y;
    rest = min(rest, -0.02);
    float scale = min(1.0, -0.6 * rest / top);
    vec2 flow = dir.xz / dir.y;                       // (blocks along the ray per block of height)
    float away = length(flow);
    // (waves lower than a pixel hide nothing, nor do any seen from high up)
    scale *= smoothstep(0.7, 1.4, top / 2.6 * away / footprint) * (1.0 - smoothstep(60.0, 110.0, -rest));
    if (scale <= 0.0) return vec2(0.0);
    top *= scale;
    scale *= WATER_WAVE_STRENGTH;
    float each = 2.0 * top / float(steps), stride = each * away;
    int n = td_wave_bands(), used = 0, band[3];
    vec2 at = td_wave_p(rest * flow);
    TdPlace place[3];
    float sds[3], lods[3], got = 0.0, steep = 0.0;
    for (int b = 0; b < n && used < 3; b++) {
        float sd = td_wave_sd(st, b, mpb);
        if (sd * sd < 0.04 * all) continue;
        TdBand k = td_wave_band(b);
        float lod = max(td_wave_lod(k, footprint), 1.0);
        if (lod >= 4.0) break;
        band[used] = b; sds[used] = sd * scale; lods[used] = floor(lod);
        place[used] = td_wave_place(b, k, at, td_wave_turned(st, b));
        used++;
        got += sd * sd;
        steep += sd * sd * k.cell.w * k.cell.w;
        if (got > 0.88 * all) break;
    }
    if (used == 0) return vec2(0.0);
    float m = 1.0 / max(away, 1e-3);
    if (sqrt(steep) * mpb * scale * away < 0.4) {
        // looking down steeper than the waves are: the height at rest, then the height where that one is met
        float h0 = 0.0, h1 = 0.0;
        for (int j = 0; j < used; j++) h0 += sds[j] * td_wave_read_height(band[j], place[j], vec2(0.0), lods[j]);
        for (int j = 0; j < used; j++) h1 += sds[j] * td_wave_read_height(band[j], place[j], h0 * flow, lods[j]);
        footprint *= clamp(m / max(m + (h0 - h1) * h0 / (h0 * h0 + 0.003 * top * top) * m, 0.1 * m), 0.5, 2.0);
        return (rest + h1) * flow - td_wave_scene.xz;
    }
    float y = top, above = top, y1 = top, above1 = top;
    for (int i = 0; i <= steps; i++) {
        y1 = y; above1 = above;
        y = top - each * float(i);
        float h = 0.0;
        for (int j = 0; j < used; j++) h += sds[j] * td_wave_read_height(band[j], place[j], y * flow, lods[j]);
        above = y - h;
        if (above <= 0.0) break;
    }
    if (above1 <= 0.0) above1 = each;
    float part = clamp(above1 / max(above1 - above, 1e-4), 0.0, 1.0), found = mix(y1, y, part);
    // the surface's slope away from the eye, from what the two last steps tell
    float slope = y1 > y ? ((y - above) - (y1 - above1)) / ((y1 - y) * away) : 0.0;
    footprint *= clamp(m / max(m + slope, 0.1 * m), 0.25, 2.0);
    return (rest + found) * flow - td_wave_scene.xz;
}

// (the waves' own relief comes with their normal, at every distance)
vec2 get_water_parallax_coord(
    vec3 tangent_dir,
    vec2 coord,
    vec2 flow_dir,
    bool flowing_water
) {
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    if (td_surf_on()) return coord;
#endif
    if (td_waves_on() && !flowing_water && td_wave_has_context && abs(td_wave_tbn[2].y) >= 0.99) return coord;
    return td_photon_get_water_parallax_coord(tangent_dir, coord, flow_dir, flowing_water);
}

// Where the line of sight meets the waves (td_wave_offset), once a pixel.
void td_wave_look(float share) {
    if (td_wave_scene.y > -0.05) return;
    td_wave_offset = td_wave_relief(td_wave_state, normalize(td_wave_scene), td_wave_footprint) * share;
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
    Of the sea's bands only those are worked out that a river has and a pixel of this footprint shows, with the numbers that
    td_wave_prepare_sea gives them.
*/
vec2 td_river_wind(TdSea sea, vec2 flow, float footprint) {
    TdSeaParts q;
    TdWaveState st = td_wave_start(sea, td_wave_scene.xz, td_wave_depth, td_wave_skylight, q);
    if (st.calm) return vec2(0.0);
    float mpb = td_wave_mpb(), f = max(footprint, 1e-4);
    vec2 p = td_wave_p(td_wave_scene.xz);
    float ph = fract(uRiverBox.w), ph2 = fract(uRiverBox.w + 0.5);
    float w1 = 1.0 - abs(2.0 * ph - 1.0), w2 = 1.0 - w1, norm = 1.0 / sqrt(w1 * w1 + w2 * w2);
    vec2 p1 = p - flow * ((ph - 0.5) * TD_RIVER_CYCLE), p2 = p - flow * ((ph2 - 0.5) * TD_RIVER_CYCLE);
    vec2 grad = vec2(0.0);
    int n = td_wave_bands();
    // Water too shallow for its waves breaks them, by what all bands hold together: only there all of them are worked out. (A
    // shoal makes waves no more than twice as high, td_wave_shoal.)
    vec4 span = td_wave_number(4, TD_LAST_HEAVED);
    bool shallow = st.depth_m >= 0.0, whole = span.w < 0.5 || shallow && 0.55 * st.depth_m < 8.1 * sqrt(q.var.x + q.var.y) + 1e-3;
    if (whole) st = td_wave_prepare_sea(sea, td_wave_scene.xz, td_wave_depth, td_wave_skylight);
    vec2 below = td_wave_longer(q, span);
    for (int b = TD_LAST_HEAVED + 1; b < n; b++) {   // (a river's fetch raises no longer ones)
        span = td_wave_number(4, b);
        if (span.w < 0.5) continue;
        float lod = td_wave_lod(span, f);
        if (lod >= 4.0) break;                       // (the ones after it are shorter still)
        TdBand k = td_wave_band(b);
        vec3 e = vec3(0.0);
        if (whole) {
            e = st.energy[b];
        } else {
            vec2 up = td_wave_longer(q, span);
            float ks = shallow ? td_wave_shoal(k.cell.z, st.depth_m) : 1.0;
            e = td_wave_energy(q, k, b, up, below) * (ks * ks);
            e *= st.scale * st.scale;
            below = up;
        }
        float sd = td_wave_sd_of(e, st.norm_ws, st.norm_sw, mpb);
        if (sd <= 0.0) continue;
        // the band's waves spread some 50 degrees to either side of the wind
        float along = k.cell.z * mpb / td_wave_omega(k.cell.z), left = 0.0;
        for (int j = -1; j <= 1; j++) {
            vec2 d = st.wind_dir + 1.2 * float(j) * vec2(-st.wind_dir.y, st.wind_dir.x);
            float r = dot(flow, d) / length(d) * along;
            float s = 0.5 + 0.5 * sqrt(max(1.0 + 4.0 * r, 0.0));
            float a = min(1.0 / sqrt(max(s * (s + 2.0 * r), 0.2)), 2.2) * smoothstep(-0.249, -0.20, r);
            left += a * a / 3.0;
        }
        float steep = sd * k.cell.w * mpb, turn = td_wave_turned_of(st.turn, e);
        grad += steep * sqrt(left) * norm * (w1 * td_wave_sample(b, k, p1, lod, turn).zw + w2 * td_wave_sample(b, k, p2, lod, turn).zw);
    }
    return grad;
}

// Running water: its own ripples, boils, standing waves and white water (td_photon_river.glsl), and the wind's.
vec3 td_river_water_normal(TdRiver river, vec3 flat_normal, float skylight) {
    td_wave_footprint_ensure();
    float foam, light;
    vec2 relief;
    vec2 grad = td_river_surface(river, td_wave_scene.xz, td_wave_footprint, foam, relief, light);
    // (not td_wave_ensure: a river has the wind's ripples only)
    TdSea sea = td_wave_in_lee(td_wave_sea(td_wave_world(td_wave_scene.xz), td_wave_surface_y()), td_open_water(td_wave_scene.xz));
    vec2 wind = td_river_wind(sea, river.flow, td_wave_footprint);
    grad = (grad + wind * (1.0 - 0.7 * foam)) * WATER_WAVE_STRENGTH + relief;
    vec3 n = flat_normal * sign(flat_normal.y);
    n = normalize(vec3(n.x / max(n.y, 0.3) - grad.x, 1.0, n.z / max(n.y, 0.3) - grad.y));
    n = normalize(mix(vec3(0.0, 1.0, 0.0), n, river.on));
    if (td_wave_scene.y < 0.0) n = td_river_facing(n, normalize(td_wave_scene));   // (from above)
    td_wave_foam = foam * river.on * clamp(uWaveCtl.x, 0.0, 1.0);
    td_wave_foam_light = light;
    td_wave_air = clamp(1.3 * river.white + td_river_air, 0.0, 1.0) * river.on;
    td_wave_roughness = sqrt(0.002 * 0.002 + 0.004 * smoothstep(0.1, 0.6, td_wave_footprint) * min(length(river.flow), 4.0));
    if (flat_normal.y < 0.0) n = -n;
    return n * td_wave_tbn;
}

// The side of falling river water: a curtain of white threads that comes down as fast as a body falls (td_photon_fall.glsl).
// at: the place on it (from the camera); side: the way it faces.
vec3 td_fall_water_normal(TdFall fall, vec3 at, vec3 side) {
    td_wave_footprint_ensure();
    float y = float(cameraPositionInt.y) + cameraPositionFract.y + at.y, h = max(fall.lip - y, 0.0), v0 = fall.speed;
    float late = (sqrt(v0 * v0 + 2.0 * TD_FALL_G * h) - v0) / TD_FALL_G;
    // clear at the lip, closed but for gaps some way down, all froth where it goes into the pool
    float cover = mix(0.60, 0.74, smoothstep(0.0, 0.9, h)) + 0.18 * (1.0 - smoothstep(0.0, 0.5, h));
    cover = mix(cover, 0.97, 1.0 - smoothstep(0.05, 0.55, y - fall.foot));
    float light, part;
    vec2 relief;
    float white = td_fall_white(at.xz, late, cover, td_wave_footprint, light, relief, part);
    // (it leans out along the current)
    vec2 flow = td_river_texel((cameraPositionFract.xz + at.xz - 0.5 * side.xz - uRiverBox.xy) / uRiverBox.z).xy;
    vec3 along = vec3(flow.x, 0.0, flow.y) / max(length(flow), 1e-3);
    if (dot(along, side) < 0.2) along = side;
    vec3 n = 0.65 * side + 0.35 * along + vec3(0.0, mix(0.75, 0.30, smoothstep(0.0, 0.7, h)), 0.0);
    n = normalize(normalize(n) - vec3(relief.x, 0.0, relief.y));
    td_wave_foam = white * clamp(uWaveCtl.x, 0.0, 1.0);
    td_wave_foam_light = light;
    td_wave_air = mix(0.35, 0.9, smoothstep(0.0, 0.8, h));
    td_wave_roughness = 0.12;
    td_wave_falls = true;
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    float shut = td_wave_foam < 0.995 ? td_fall_shut(part) : 1.0;   // (nothing shows through whole foam)
    td_fall_film = mix(0.45, 1.0, shut);
    td_fall_deep = mix(0.1, 2.0, shut);
    td_surf_bent = 0.2;   // (what is seen through so thin a film is hardly bent)
#endif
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
        td_wave_foam_light = 1.05 * td_surf_dusk;
        td_wave_roughness = 0.6;
        return n0 * td_wave_tbn;
    }
    td_wave_ensure(world_pos, 1.0);
    // the long waves are the mesh's own: what is left are the short ones
    TdWaveState st = td_wave_state;
    // (at the sheet's border, where it lies flat, it must look like the sea beside)
    // (but not where a wave stands high: the lip's number lies between, and the open sea's whitecaps on it made it pale)
    float keep = clamp(1.0 - 4.0 * td_surf0.w, 0.0, 1.0) * (1.0 - max(td_surf_lip(), td_surf_hangs));
    if (keep > 0.0) td_wave_look(keep);
    st.norm_ws *= mix(0.06, 1.0, keep);
    st.norm_sw *= keep;
    TdWaveSurface s = td_wave_surface(st, td_wave_p(td_wave_scene.xz + td_wave_offset + td_surf_warp(td_wave_scene.xz) * (1.0 - keep)), td_wave_footprint);
    vec2 g = -s.normal.xz / max(s.normal.y, 0.2);
    g = mix(g, 0.62 * g + td_surf_ripples(td_wave_scene.xz, 0.75 * sqrt(s.mss), td_wave_footprint), 1.0 - keep);
    // (the wave's face is stretched smooth as it stands up; the film that runs over the sand is too thin for more than small ripples)
    g *= 1.0 - 0.65 * smoothstep(0.10, 0.45, 1.0 - n0.y);
    if (td_surf_sand()) g *= mix(0.25, 1.0, smoothstep(0.01, 0.12, td_surf0.z));
    vec2 relief;
    float light;
    float foam = td_surf_foam(td_wave_scene.xz, td_wave_footprint, relief, light) * clamp(uWaveCtl.x, 0.0, 1.0);
    // (down the upright side of a step of sand only wetness runs, no foam)
    if (td_surf_sand() && n0.y < 0.7) {
        td_wave_foam = 0.0;
        td_wave_air = 0.0;
        td_wave_roughness = 0.35;
        return n0 * td_wave_tbn;
    }
    // (towards its border the sheet takes on the open sea's white water; not where it lies still between its waves: there the
    // open sea counts all as breaking that is as shallow as that, a milky veil over the clear shallows)
    float edge = clamp((keep - 0.3) * (1.0 / 0.7), 0.0, 1.0);
    float solid = 0.0, caps = edge > 0.0 ? edge * td_wave_foam_cover(st, s, td_wave_p(td_wave_scene.xz + td_wave_offset), td_wave_world(td_wave_scene.xz + td_wave_offset), solid) : 0.0;
    if (caps > 0.004) {
        vec2 rough;
        float bright, white = max(td_foam(td_wave_scene.xz + td_wave_offset, caps, td_wave_footprint, rough, bright), edge * solid);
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
    // (round the lip's thin edge the smoothed direction runs far past the way the surface itself faces: it would be a mirror
    // for the bright water in front of the wave, a pale stripe all along it)
    n = normalize(n - v * max(dot(n, v) + mix(0.04, 0.40, smoothstep(0.0, 0.3, td_surf_lip()) * (1.0 - smoothstep(0.15, 0.45, -dot(n0, v)))), 0.0));
    td_surf_wave = n;
    td_wave_foam = foam;
    td_wave_foam_light = light;
    td_wave_air = td_surf0.y;
    td_wave_roughness = sqrt(0.002 * 0.002 + s.rest * (1.0 - 0.9 * td_surf_near) + td_surf_rest);
    // (wet sand the water has left shines dully, by its grains)
    if (td_surf_sand()) td_wave_roughness = max(td_wave_roughness, 0.22 * (1.0 - smoothstep(0.005, 0.04, td_surf0.z)));
    // (the open sea's, up to the sheet's border)
    // (and on its level water and the backs of its waves from some way off, where no pixel shows the ripples any more: without
    // it those would mirror the white of the horizon, and stand out from the dark sea around them)
    float seen = max(keep, smoothstep(24.0, 48.0, td_surf_eye) * smoothstep(0.85, 0.97, n0.y) * (1.0 - td_surf_lip()));
    if (seen > 0.0 && n.y > 0.1 && s.rest > 0.0) {
        vec2 q = td_wave_seen_slope(-n.xz / n.y, s.rest * seen, v, st.wind_dir);
        // (within the surf the ripples break up what the water mirrors: the edge of the wave behind, the beach)
        td_wave_seen = normalize(mix(n, normalize(vec3(-q.x, 1.0, -q.y)), seen));
    }
    return n * td_wave_tbn;
}
#endif

// The back of a wave that slopes away from the eye is hidden by its crest: what is seen in its place just grazes it. (Without
// this it is lit from behind, a black slit on the far sea when the waves are high.)
vec3 td_wave_facing(vec3 n) {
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
    // (a river's water where it runs out into the sea: how much of it, its look, its foam, that one's light, bubbles, roughness)
    float runs = 0.0;
    vec3 run = vec3(0.0);
    vec4 ran = vec4(0.0);
    if (td_waves_on() && td_wave_has_context) {
        if (td_fall_found) return td_fall_water_normal(td_fall_here, td_fall_scene, td_fall_side);
        if (td_fall_level) {
            td_wave_scene = td_fall_scene;
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
            if (td_fall_slid >= 0.0) {
                // (a pixel's size on the slide, not on the side of the blocks before it, and no bed bent to splinters)
                float eye = -(gbufferModelView * vec4(td_fall_scene, 1.0)).z;
                td_wave_footprint = eye / (gbufferProjection[1][1] * 0.5 * view_res.y * taau_render_scale * clamp(abs(dot(td_fall_side, normalize(td_fall_scene))), 0.2, 1.0));
                td_surf_bent = 0.25;
            }
#endif
            flat_normal = vec3(0.0, 1.0, 0.0);
            flowing_water = false;
        }
        float y = float(cameraPositionInt.y) + cameraPositionFract.y + td_wave_scene.y;
        if (abs(flat_normal.y) > 0.5) {
            TdRiver river = td_river(td_wave_scene.xz);
            if (river.on > 0.0) {
                TdFall fall = td_fall_of(td_fall_looked && !td_fall_level ? td_fall_own : td_fall_texel(td_wave_scene.xz), y);
                if (river.mouth < 0.99 && td_wave_applies(flat_normal, flowing_water)) {
                    runs = river.on;
                    river.on = 1.0;
                }
                // The top of a curtain is the river's water on its way over the lip, not the white water below it, which the map
                // has in the same block: a smooth tongue that breaks where it bends over, a bright rim.
                bool falls = !td_slides(fall), slides = td_fall_level && td_fall_slid >= 0.0;
                bool brink = fall.on && y > max(fall.foot + 0.6, fall.lip - 0.9) && flat_normal.y > 0.0, foot = !falls && !brink && !slides && flat_normal.y > 0.0;
                if (brink && falls && td_wave_depth > fall.lip - fall.foot - 0.3 || foot) {
                    // (where the sight goes on below the foot, out beyond the lip, the river's bed has ended before it)
                    float past = td_fall_sheet(td_wave_scene.xz * (foot ? 1.0 : 1.0 + (fall.foot + 0.3 - y) / min(td_wave_scene.y, -1e-3)), fall.foot + 0.5);
                    if (foot) river.white = max(river.white, min(0.45 + 0.15 * fall.speed, 1.0) * smoothstep(0.02, 0.30, past));   // (white from the end of a slide on)
                    else td_fall_lip = max(td_fall_lip, 1.0 - smoothstep(TD_FALL_EDGE - 0.1, TD_FALL_EDGE + 0.2, past));
                }
                if (brink || slides) river.white *= smoothstep(1.0, 1.5, td_fall_from);
                // (the river's own ripples end at the beginning of a slide: the water is drawn out smooth there)
                float gone = slides ? td_fall_slid : 0.0, ripples = 1.0 - smoothstep(0.12, 0.30, gone);
                vec3 n = td_fall_side * td_wave_tbn;
                if (ripples > 0.0) {
                    n = td_river_water_normal(river, slides ? td_fall_side : flat_normal, skylight);
                    if (slides) n = normalize(mix(td_fall_side * td_wave_tbn, n, ripples));
                } else {
                    td_wave_foam = td_wave_air = 0.0;
                    td_wave_roughness = 0.02;
                }
                float rim = 1.0 - smoothstep(0.0, 0.6, td_fall_from), light, part;
                if (slides || brink && falls && td_fall_from < 0.8) {
                    // (down a slide threads of white run together; what came over its beginning at one moment stays together: it is looked for there)
                    vec2 relief, down = td_fall_side.xz / max(length(td_fall_side.xz), 1e-3) * (slides ? td_slide_reach(td_fall_here) - td_fall_from : 0.0);
                    float cover = slides ? mix(0.34, 0.62, smoothstep(0.2, 0.8, gone)) + 0.36 * smoothstep(0.78, 1.0, gone) : mix(0.04, 0.64, rim);
                    float white = td_fall_white(td_wave_scene.xz - down, slides ? 0.45 * gone : -td_fall_from / fall.speed, cover, td_wave_footprint, light, relief, part);
                    // (they begin here sooner and there later, and never at once)
                    white *= clamp(uWaveCtl.x, 0.0, 1.0) * (slides ? smoothstep(0.0, 0.55, gone - 0.45 * part) : 1.0 - smoothstep(0.4, 0.8, td_fall_from));
                    if (slides) n = normalize(n - vec3(relief.x, 0.0, relief.y) * (0.3 + 0.7 * white) * gone * td_wave_tbn);
                    if (white > td_wave_foam) td_wave_foam_light = light;
                    td_wave_foam = max(white, td_wave_foam);
                }
                if (slides) td_wave_air = max(td_wave_air, 0.6 * smoothstep(0.35, 1.0, gone));
                else if (brink && falls) td_wave_air = max(0.35 * rim, td_wave_air * smoothstep(1.0, 1.5, td_fall_from));
                if (runs <= 0.0) return n;
                run = td_wave_tbn * n;
                ran = vec4(td_wave_foam, td_wave_foam_light, td_wave_air, td_wave_roughness);
            }
        } else {
            TdFall fall = td_fall_at(td_wave_scene.xz - 0.5 * flat_normal.xz, y);
            if (fall.on) return td_fall_water_normal(fall, td_wave_scene, flat_normal);
        }
    }
    if (!td_wave_applies(flat_normal, flowing_water)) {
        return td_photon_get_water_normal(world_pos, flat_normal, coord, flow_dir, skylight, flowing_water);
    }
    td_wave_ensure(world_pos, skylight);
    td_wave_look(1.0);
    vec2 xz = td_wave_scene.xz + td_wave_offset;
    TdWaveSurface s = td_wave_surface(td_wave_state, td_wave_p(xz), td_wave_footprint);
    vec3 n = flat_normal.y < 0.0 ? -s.normal : s.normal;
    float solid;
    float cover = td_wave_foam_cover(td_wave_state, s, td_wave_p(xz), td_wave_world(xz), solid);
    // (the pattern of the foam: threads and holes where it is thin; its mean where no pixel shows them)
    vec2 relief;
    td_wave_foam = cover > 0.004 ? max(td_foam(xz, cover, td_wave_footprint, relief, td_wave_foam_light), solid) : 0.0;
    td_wave_foam = mix(td_wave_foam, 0.8 * cover, smoothstep(0.3, 1.2, td_wave_footprint));
    if (td_wave_foam > 0.0) n = normalize(n - vec3(relief.x, 0.0, relief.y) * td_wave_foam * sign(n.y));
    n = td_wave_facing(n);
    td_wave_air = clamp(1.5 * cover, 0.0, 1.0);
    td_wave_roughness = sqrt(0.002 * 0.002 + s.rest);
    td_wave_seen = n;
    if (n.y > 0.1 && s.rest > 0.0) {
        vec2 g = td_wave_seen_slope(-n.xz / n.y, s.rest, normalize(td_wave_scene), td_wave_state.wind_dir);
        td_wave_seen = normalize(vec3(-g.x, 1.0, -g.y));
    }
    if (runs > 0.0) {
        n = normalize(mix(n, run, runs));
        td_wave_seen = normalize(mix(td_wave_seen, run, runs));
        float white = mix(td_wave_foam, ran.x, runs);
        td_wave_foam_light = mix(td_wave_foam_light, ran.y, runs * ran.x / max(white, 1e-3));
        td_wave_foam = white;
        td_wave_air = mix(td_wave_air, ran.z, runs);
        td_wave_roughness = mix(td_wave_roughness, ran.w, runs);
    }
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    td_surf_wave = n;
#endif
    return n * td_wave_tbn;
}

#if defined INCLUDE_MISC_MATERIAL   // (programs that know Photon's materials)
// The water's material with the waves' unresolved roughness and foam (gbuffers_water).
void td_wave_material(inout Material material, inout float alpha) {
    if (td_wave_roughness < 0.0) return;
    float foam = td_wave_foam;
    // (dense fresh foam sends back some 0.55 of the light, Whitlock and others 1982; dry sand 0.4, but the game's 0.62:
    // foam keeps the same step above it, except in the surf, whose foam has its full light)
    vec3 white = vec3(0.69, 0.705, 0.71);
    material.roughness = mix(max(material.roughness, td_wave_roughness), 0.6, foam);
    // water full of bubbles sends light back, pale green
    float air = td_wave_air * (1.0 - foam);
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    // (the less of it the thinner it runs out over the sand)
    if (td_surf_on() && td_surf1.w == 0.0) air *= max(smoothstep(0.05, 0.9, td_surf0.z), td_surf_lip());
#endif
    material.albedo = mix(material.albedo, TD_AERATED, 0.75 * air);
    alpha = mix(alpha, 0.75, 0.75 * air);
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    // the ground the straight view misses, as Photon would show it through this water (its opacity is that of red light);
    // the ground lies flat to the light, however steep the water over it stands
    float lies = (max(light_dir.y, 0.0) + 0.3) / (max(dot(normalize(td_surf_normal), light_dir), 0.0) + 0.3);
    float sandy = td_surf_turbid(), bare = td_surf_missed * (1.0 - 0.75 * air);
    // (its share is in the opacity already, by which the colour is multiplied: not once more in the colour, or half of it
    // drawn over Photon's own is darker than either)
    float cover = max(alpha, max(max(sandy, td_surf_veil), td_surf_missed)), share = min(bare / max(cover, 1e-3), 1.0);
    if (bare * (1.0 - sandy) * (1.0 - foam) > 0.01) {
        material.albedo = mix(material.albedo, td_surf_ground() * clamp(lies, 0.6, 1.7), share);
        td_surf_focus *= bare * (1.0 - sandy) * (1.0 - foam);
    }
    material.albedo = mix(material.albedo, td_surf_mud(), sandy);
    material.albedo = mix(material.albedo, td_surf_body(), td_surf_veil);
    alpha = cover;
    // (Photon takes water for a stuff like wax or leaves: half the sun's light on it, and a lot that shines through. What the
    // sheet shows, ground, sand and foam, would be white with it, without light and shade; what does come through a wave is
    // td_surf_glow and the water's own scattering. The half that is left is right for wet ground: 0.22 for the game's sand)
    if (td_surf_on()) {
        // (flying drops do shine through, by half)
        float drops = step(0.5, td_surf1.w);
        material.sss_amount *= 0.5 * drops;
        material.sheen_amount = 0.0;
        material.albedo *= 0.5;
        white *= mix(0.82, 0.92, drops);
    } else if (td_surf_missed > 0.0) {   // (the open sea's bed too, as far as it is drawn)
        material.sss_amount *= 1.0 - share;
        material.sheen_amount *= 1.0 - share;
        material.albedo *= 1.0 - 0.5 * share;
        white *= mix(1.0, 0.82, bare);
    }
#endif
    if (td_wave_falls) {
        material.sss_amount *= 0.4;   // (froth lets less light through than Photon's water: it has a shaded side)
        // Between the threads lies the wet ground behind the fall with a film of water over it, dark; clearer at the lip,
        // where the river's own water bends over. Not what the game has behind it: there the river's side ends at its bed,
        // a hard line across every gap.
        float down = smoothstep(0.35, 0.9, td_wave_air);
        alpha = td_fall_film + (1.0 - td_fall_film) * foam;
        material.albedo = (mix(vec3(0.040, 0.070, 0.076), vec3(0.030, 0.034, 0.031), down) * td_fall_film * (1.0 - foam) + white * td_wave_foam_light * foam) / alpha;
        td_fall_film = alpha;
        return;
    }
    // (over the lip of a fall the river's bed has ended: whole water, as on the first of the way down)
    material.albedo = mix(material.albedo, vec3(0.026, 0.046, 0.054), td_fall_lip);
    alpha = mix(alpha, 1.0, 0.85 * td_fall_lip);
    material.albedo = mix(material.albedo, white * td_wave_foam_light, foam);
    alpha = mix(alpha, 1.0, foam);
}

// For the mirror reflections: Photon draws water's reflections sharp and fades them on rough
// materials; keep the sea's reflection (its glitter is in the highlight), fade it on foam. With rough reflections
// on (SSR_ROUGHNESS_SUPPORT and SPECULAR_MAPPING) Photon never fades water's: the foam's fade is applied here,
// as Photon's fade would for roughness 0.6.
void td_wave_reflection_material(inout Material material, inout vec3 normal) {
    if (td_wave_seen.y > 0.0) normal = normalize(mix(td_wave_seen, normal, td_wave_foam));
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
    // (a breaking wave's face and lip also mirror downwards, and there lies water. Photon looks for the mirrored thing among
    // the solid ones and finds the sand under that water, in full sunlight and with the edges of its search: rather nothing)
    // (a steep face mirrors the low edge of the beach just as ragged)
    if (td_surf_on()) {
        vec3 v = normalize(td_wave_scene);
        float up = reflect(v, normal).y;
        float kept = mix(smoothstep(0.0, 0.30, up), smoothstep(-0.30, -0.02, up), smoothstep(0.45, 0.8, normal.y));
        material.ssr_multiplier *= mix(1.0, kept, smoothstep(0.08, 0.3, -dot(v, normal)));   // (its outline mirrors all light)
    }
#endif
    // (nor does the river on its way down a step: the bed of the water below it; further down it is torn and mirrors nothing whole)
    if (td_fall_level && td_fall_slid >= 0.0) material.ssr_multiplier *= smoothstep(-0.05, 0.25, reflect(normalize(td_wave_scene), normal).y) * (1.0 - smoothstep(0.25, 0.55, td_fall_slid));
    if (td_wave_roughness < 0.0) return;
    if (td_wave_falls) material.ssr_multiplier *= 0.0;   // (torn water mirrors nothing whole)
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
