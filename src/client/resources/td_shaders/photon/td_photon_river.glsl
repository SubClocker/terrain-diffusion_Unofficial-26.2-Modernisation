/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The surface of running water: it moves at the river's own speed and direction (uRiverWakeTex, from the hydraulics that
    also push swimmers), and its look follows from that speed.

      - Boils and ripples ride on the water: noise carried along with the flow. The flow differs from place to place, so
        the pattern would shear without end; two copies half a cycle apart, each started afresh while the other shows,
        keep it whole (Max and Becker 1995; Vlachos 2010's flow maps), with a new pattern each cycle.
      - Standing waves stay in place while the water runs through them: over riffles and in rapids, their length is that of
        a wave which the current just holds, 2 pi v^2 / g (0.6 m at 1 m/s, 2.6 m at 2 m/s).
      - White water where it runs fast or drops a step, in shreds that the current draws out and carries off.
*/
#if !defined TD_PHOTON_RIVER_INCLUDED
#define TD_PHOTON_RIVER_INCLUDED

#include "/include/td/td_photon_surf.glsl"
#include "/include/td/td_photon_wake.glsl"

const float TD_RIVER_CYCLE = 3.2;   // s
float td_river_air = 0.0;           // bubbles in the water behind what stands in it, 0..1 (td_river_surface)

struct TdRiver {
    vec2 flow;      // blocks/s
    float white;    // 0..1
    float on;       // 0..1
};

TdRiver td_river(vec2 scene_xz) {
    TdRiver r = TdRiver(vec2(0.0), 0.0, 0.0);
    if (uRiverBox.z <= 0.0) return r;
    vec2 uv = (cameraPositionFract.xz + scene_xz - uRiverBox.xy) / uRiverBox.z;
    vec2 e = min(uv, 1.0 - uv);
    float inside = smoothstep(0.0, 0.06, min(e.x, e.y));
    if (inside <= 0.0) return r;
    vec4 t = td_river_texel(uv);
    if (t.w < 0.01) return r;
    r.flow = t.xy / t.w;   // (texels without running water hold zeros)
    r.white = max(t.z, 0.0) / t.w;
    r.on = inside * smoothstep(0.05, 0.4, t.w);
    return r;
}

// How much the surf's mesh covers the sea here (0..1): the still water under it lies still.
float td_surf_cover(vec2 scene_xz) {
    if (uRiverBox.z <= 0.0) return 0.0;
    vec2 uv = (cameraPositionFract.xz + scene_xz - uRiverBox.xy) / uRiverBox.z;
    if (clamp(uv, 0.0, 1.0) != uv) return 0.0;
    return clamp(-td_river_texel(uv).z, 0.0, 1.0);
}

// Value noise of k cells a block drawn out along the current (samples in a row along it, pace blocks apart), 0..1 with its
// contrast restored.
float td_river_streaks(vec2 at, vec2 dir, int k, float pace, uint salt) {
    float sum = 0.0;
    for (int j = -3; j <= 3; j++) {
        vec2 q = (cameraPositionFract.xz + at + dir * (pace * float(j))) * float(k);
        vec2 i = floor(q), f = q - i;
        ivec2 c = cameraPositionInt.xz * k + ivec2(i);
        f = f * f * (3.0 - 2.0 * f);
        sum += mix(mix(td_foam_hash(c, salt), td_foam_hash(c + ivec2(1, 0), salt), f.x),
                   mix(td_foam_hash(c + ivec2(0, 1), salt), td_foam_hash(c + ivec2(1, 1), salt), f.x), f.y);
    }
    return smoothstep(0.34, 0.66, sum / 7.0);
}

/*
    Slopes (x, z) of the running surface; foam its white water's cover, relief the foam's, light its brightness.
*/
vec2 td_river_surface(TdRiver r, vec2 scene_xz, float footprint, out float foam, out vec2 relief, out float light) {
    foam = 0.0;
    relief = vec2(0.0);
    light = 0.0;
    float speed = length(r.flow);
    float v = 0.5 * speed;                              // real m/s (2 blocks/s to 1 m/s)
    vec2 dir = speed > 1e-3 ? r.flow / speed : vec2(1.0, 0.0);
    // (round what stands in the river: td_photon_wake.glsl)
    TdWake wake = td_wake(scene_xz, dir, speed, footprint);
    td_river_air = wake.air;
    v *= 1.0 - 0.75 * wake.slack;
    vec2 grad = wake.grad;
    float a1 = min(0.022 + 0.050 * v + 0.16 * r.white, 0.30) * (1.0 - 0.85 * wake.slack) * (1.0 - 0.35 * wake.near);
    // foam gathers where fast water runs along slow
    float shear = 0.0, bunch = 0.0, pace = 0.2;
    vec2 wind = vec2(0.0);
    if (r.white > 0.003 && r.white < 0.30) {
        vec2 across = vec2(-dir.y, dir.x) * 3.0, base = cameraPositionFract.xz + scene_xz - uRiverBox.xy;
        // (and in other lines, which the river's bed sets: some places hold much of it and most none)
        float held = 0.5 * (td_foam_patches(scene_xz + dir * 2.5, 2, 91u) + td_foam_patches(scene_xz - dir * 2.5, 2, 91u));
        float wide = td_foam_patches(scene_xz, 4, 92u);
        bunch = smoothstep(0.50, 0.80, 0.65 * held + 0.35 * wide);
        // the current is never straight: its threads wind, and are here longer and there shorter
        wind = vec2(-dir.y, dir.x) * (0.9 * (td_foam_patches(scene_xz, 2, 93u) - 0.5) + 0.25 * (td_foam_patches(scene_xz, 1, 94u) - 0.5));
        pace = mix(0.10, 0.28, smoothstep(0.25, 0.75, td_foam_patches(scene_xz, 2, 95u)));
        shear = clamp(abs(length(td_river_texel((base + across) / uRiverBox.z).xy) - length(td_river_texel((base - across) / uRiverBox.z).xy)) / max(speed, 0.5) * 3.0 - 0.2, 0.0, 1.0);
    }
    float near = 1.0 - smoothstep(0.04, 0.22, footprint), mid = 1.0 - smoothstep(0.15, 0.6, footprint);
    // standing waves, their crests across the current, drawn in the two nearest of 16 fixed directions
    float stand = smoothstep(0.35, 1.0, v) * (0.35 + 0.90 * r.white) * mid * (1.0 - wake.near), crest = 0.0;   // (behind a thing stand its own waves)
    if (stand > 0.03) {
        float len = clamp(0.64 * v * v, 0.7, 5.0);
        float o = log2(len);
        float a = atan(dir.y, dir.x) * (16.0 / 3.14159265), a0 = floor(a), t = a - a0;
        // a crest's place is told within its own square kilometre, exact however far from the world's origin that is; at
        // the squares' borders the crests die down
        ivec2 square = cameraPositionInt.xz >> 10;
        vec2 place = vec2(cameraPositionInt.xz - (square << 10)) + cameraPositionFract.xz + scene_xz, over = floor(place / 1024.0);
        place -= 1024.0 * over;
        uint of = uint((square.x + int(over.x)) * 7 + (square.y + int(over.y)) * 13) * 37u;
        vec2 border = min(place, 1024.0 - place);
        stand *= smoothstep(0.0, 4.0, min(border.x, border.y));
        for (int j = 0; j < 2; j++) {
            float ang = (a0 + float(j)) * (3.14159265 / 16.0);
            vec2 e = vec2(cos(ang), sin(ang));
            uint salt = uint(int(mod(a0 + float(j) + 32.0, 32.0))) + 300u + of;
            float ow = fract(o), l0 = exp2(floor(o));
            for (int q = 0; q < 2; q++) {
                float l = l0 * float(1 + q);
                vec2 p = vec2(dot(place, e), dot(place, vec2(-e.y, e.x))) / l;
                vec2 c = vec2(p.x * 0.45, p.y * 0.30), ci = floor(c), cf = c - ci;
                cf = cf * cf * (3.0 - 2.0 * cf);
                ivec2 n = ivec2(ci);
                float nse = mix(mix(td_foam_hash(n, salt), td_foam_hash(n + ivec2(1, 0), salt), cf.x),
                                mix(td_foam_hash(n + ivec2(0, 1), salt), td_foam_hash(n + ivec2(1, 1), salt), cf.x), cf.y);
                float at = 6.2831853 * p.x + 9.0 * nse, here = smoothstep(0.35, 0.8, nse) * (j == 0 ? 1.0 - t : t) * (q == 0 ? 1.0 - ow : ow);
                grad += e * (cos(at) * 0.36 * stand * here);
                crest += sin(at) * here;
            }
        }
    }
    // boils, ripples and white water ride on the current
    float norm = 0.0, foam_w = 0.0;
    vec2 ride = vec2(0.0);
    vec4 loose = vec4(0.0);   // (opacity, light and relief of what no one thing in the river has left)
    for (int i = 0; i < 2; i++) {
        float c = uRiverBox.w + 0.5 * float(i);
        float ph = fract(c), w = 1.0 - abs(2.0 * ph - 1.0);
        uint salt = uint(int(floor(c)) & 255) * 4u + uint(i) * 2048u + 100u;
        vec2 at = scene_xz - r.flow * ((ph - 0.5) * TD_RIVER_CYCLE * (1.0 - 0.6 * wake.slack));
        vec2 g = a1 * 0.62 * mid * td_foam_noise(at, 1, salt).yz;
        if (mid > 0.0) g += a1 * 0.30 * mid * td_foam_noise(at, 3, salt + 1u).yz;
        if (near > 0.0) g += a1 * 0.085 * near * td_foam_noise(at, 9, salt + 2u).yz;
        ride += w * g;
        norm += w * w;
        float want = r.white;
        if (want > 0.003) {
            // it breaks on the standing waves' upstream faces and is drawn out into streaks below them; where the
            // water falls it is white all over
            float streak = td_river_streaks(at, dir, 2, 0.62, salt + 3u), web = smoothstep(0.10, 0.30, r.white);
            float shape = 0.12 + 1.15 * streak + 0.75 * clamp(crest, -0.4, 1.0);
            want = clamp(want * mix(shape, 1.25, smoothstep(0.80, 0.97, r.white)), 0.0, 1.0);
            vec2 rl;
            float li;
            // (on smooth fast water no net of foam all over, only single streaks along the current)
            float f = web > 0.0 ? web * td_foam(at, want, footprint, rl, li) : 0.0;
            if (web <= 0.0) { rl = vec2(0.0); li = 1.0; }
            if (web < 1.0) {
                float lot = max(bunch, shear);
                if (lot > 0.0) {
                    float t = 1.02 - 0.42 * lot, fine = mix(0.5, td_river_streaks(at + wind, dir, 5, pace, salt + 5u), mid);
                    float sum = 0.60 * fine + 0.40 * td_foam_noise(at + wind, 1, salt + 6u).x, thick = smoothstep(t - 0.17, t + 0.26, sum);
                    if (thick > 0.0 && near > 0.0) {
                        // close by it is no paint but bubbles: torn at the edges, open inside
                        vec3 a = td_foam_noise(at + 0.6 * wind, 7, salt + 7u), b = td_foam_noise(at + 0.03 * a.yz, 19, salt + 8u);
                        float torn = smoothstep(0.62 - 0.55 * thick, 0.92 - 0.55 * thick, 0.55 * a.x + 0.45 * b.x);
                        rl = near * (0.020 * a.yz + 0.007 * b.yz);
                        li = 0.80 + 0.40 * mix(0.5, b.x, near);
                        thick *= mix(1.0, torn, near);
                    }
                    f += (1.0 - web) * min(9.0 * r.white, 0.62) * thick * smoothstep(0.0, 0.25, lot);
                }
            }
            foam += w * f;
            relief += w * rl * f;
            light += w * li;
        }
        if (wake.loose * wake.cover > 0.02) {
            // (threads and shreds on the water between two wakes)
            vec3 a = td_foam_noise(at, 2, salt + 9u), b = td_foam_noise(at + 0.12 * a.yz, 6, salt + 10u);
            float t = 0.74 - 0.56 * wake.cover, f = smoothstep(t - 0.16, t + 0.26, 0.55 * a.x + 0.45 * b.x);
            if (near > 0.0 && f > 0.0) f *= mix(1.0, smoothstep(0.25, 0.65, 0.4 * b.x + 0.6 * td_foam_noise(at + 0.10 * b.yz, 17, salt + 11u).x), near * (0.9 - 0.4 * f));
            loose += w * f * vec4(1.0, 0.60 + 0.50 * b.x, 0.03 * a.yz + 0.03 * b.yz);
        }
        foam_w += w;
    }
    grad += ride / sqrt(max(norm, 1e-3));
    foam /= foam_w;
    relief /= foam_w;
    light = light > 0.0 ? light / foam_w : 1.0;
    if (loose.x > 0.0) {
        loose.yzw /= loose.x;
        float part = wake.loose * loose.x / foam_w, all = wake.foam + part;
        wake.light = mix(wake.light, loose.y, part / all);
        wake.relief += part * loose.zw;
        wake.foam = all;
    }
    // (white water shows the light and the shade of a wave more than clear water does: no light comes through it from below)
    grad *= 1.0 + 0.6 * wake.foam;
    // (what the things in the river leave behind lies over it)
    light = mix(light, wake.light, wake.foam);
    relief = relief * (1.0 - wake.foam) + wake.relief;
    foam = 1.0 - (1.0 - foam) * (1.0 - wake.foam);
    return grad;
}

// What faces the viewer (who looks along v) of a river's waves with normal n. The back of a crest is hidden by the crest
// itself, but here the surface is straight from one block's corner to the next, and round the edge some of it shows: turned
// away from the eye it would be a dark slit or a bright mirror all along the crest. So nothing is seen flatter than a part of
// how still water would be.
vec3 td_river_facing(vec3 n, vec3 v) {
    float d = -dot(n, v), least = 0.45 * abs(v.y), over = d - least;
    return normalize(n - v * (least + 0.5 * (over + sqrt(over * over + 0.0036)) - d));
}

#endif // TD_PHOTON_RIVER_INCLUDED
