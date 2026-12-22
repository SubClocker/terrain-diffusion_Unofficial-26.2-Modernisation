/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The water round what stands in a river: the standing waves, white water and slack the mod works out for the things around
    the player (WakeField, WakeWaves: still pictures, as such waves stand still while the water runs through them), and what
    moves in them: the eddies that break off left and right in turn and drift down the wake.

    All of it lies in the river texture (uRiverTex, 1024 x 1280), so that no further texture unit is needed:
      rows    0..1023  8 texels a block, 128 x 128 blocks, a block's place in it being its coordinates modulo 128:
                       slope x, slope z, white water 0..1, how much slower than the river the water is 0..1
      rows 1024..1279  from the left: the river itself (td_photon_river.glsl), 1 texel a block; the same as above averaged to
                       2 texels a block; 2 texels a block: how far behind the nearest thing and beside its middle one is
                       (blocks), its eddies' beat (a whole number of turns of the clock), how much that counts 0..1
*/
#if !defined TD_PHOTON_WAKE_INCLUDED
#define TD_PHOTON_WAKE_INCLUDED

uniform vec4 uWakeBox;   // the camera's block modulo 128 (xy), how far from the camera the picture holds (z, blocks; 0: none), 0

const vec2 TD_WAKE_TEXEL = 1.0 / vec2(1024.0, 1280.0);

struct TdWake {
    vec2 grad;     // slopes (x, z)
    float foam;    // 0..1
    float slack;   // 0..1
};

vec2 td_wake_at(vec2 q, float per, vec2 corner) {
    q -= 128.0 * floor(q * (1.0 / 128.0));
    return (corner + clamp(q * per, 0.5, 128.0 * per - 0.5)) * TD_WAKE_TEXEL;
}

float td_wake_noise(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    ivec2 c = ivec2(i);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(td_foam_hash(c, salt), td_foam_hash(c + ivec2(1, 0), salt), f.x),
               mix(td_foam_hash(c + ivec2(0, 1), salt), td_foam_hash(c + ivec2(1, 1), salt), f.x), f.y);
}

/*
    Behind a thing in slow water (under 1 m/s) the waves are too short for the picture's texels (0.64 v^2 blocks): Kelvin's
    pattern from its formula. At n / s = t off the thing the two waves that stand there are those with
    tan a = (1 -+ (1 - 8 t^2)^(1/2)) / 4 t; their phase is k0 (s + n tan a) / cos a and k = k0 / cos^2 a.
    Before it, from 0.23 m/s on, stand the ripples that surface tension drives, some millimetres long, on a hand's breadth.
    s, n: from the thing's middle (blocks); wide: its width; v: the water's speed (m/s). Slopes along and across the current.
*/
vec2 td_wake_short(float s, float n, float wide, float v, float footprint) {
    vec2 g = vec2(0.0);
    float k0 = 9.81 / max(v * v, 1e-3), out_n = sign(n + 1e-6);
    if (s > 0.0) {
        float t = max(abs(n) / s, 1e-3), q = sqrt(max(1.0 - 8.0 * t * t, 0.0)), r = length(vec2(s, n));
        float there = exp(-r * k0 * 0.018) * sqrt(6.28 / (6.28 + k0 * r)) * exp(-30.0 * max(t - 0.354, 0.0)) * smoothstep(0.4 * wide, 0.8 * wide, r);
        for (int i = 0; i < 2; i++) {
            float ta = (i == 0 ? 1.0 - q : 1.0 + q) / (4.0 * t), se = sqrt(1.0 + ta * ta), k = k0 * se * se;
            float seen = (1.0 - smoothstep(1.2, 2.4, footprint * k)) * exp(-0.0012 * k * k * wide * wide);
            if (seen > 0.0) g += vec2(1.0, ta * out_n) / se * (0.21 * seen * there * cos(k0 * se * (s + abs(n) * ta) + (i == 0 ? 0.8 : -0.8)));
        }
    } else if (v > 0.232) {
        float v2 = v * v, k = (v2 + sqrt(max(v2 * v2 - 2.865e-3, 0.0))) / 1.46e-4, r = length(vec2(s, n)), d = r - 0.55 * wide;
        float seen = (1.0 - smoothstep(1.2, 2.4, footprint * k)) * exp(-max(d, 0.0) * 4e-6 * k * k / v);
        if (seen > 0.01) g += vec2(s, n) / r * (0.12 * seen * smoothstep(0.0, 0.4, -s / r) * cos(k * d));
    }
    return g;
}

TdWake td_wake(vec2 scene_xz, vec2 dir, float speed, float footprint) {
    TdWake w = TdWake(vec2(0.0), 0.0, 0.0);
    float fade = uWakeBox.z > 0.0 ? 1.0 - smoothstep(0.8 * uWakeBox.z, uWakeBox.z, length(scene_xz)) : 0.0;
    if (fade <= 0.0) return w;
    vec2 q = uWakeBox.xy + cameraPositionFract.xz + scene_xz;
    vec4 at = textureLod(uRiverTex, td_wake_at(q, 2.0, vec2(512.0, 1024.0)), 0.0);
    if (at.w <= 0.0) return w;   // (nothing stands near here)
    vec2 side = vec2(-dir.y, dir.x), way = vec2(0.0), dimple = vec2(0.0);
    float swirl = 0.0;
    if (speed < 2.2 && at.w > 0.01 && at.z > 0.5) {
        float wide = 0.2 * speed * (819.2 / at.z);
        vec2 g = td_wake_short(at.x + 0.5 * wide, at.y, wide, 0.5 * speed, footprint);
        w.grad = (dir * g.x + side * g.y) * (fade * smoothstep(0.0, 0.2, at.w) * (1.0 - smoothstep(1.7, 2.2, speed)));
    }
    if (at.w > 0.01 && at.x > -1.0 && at.z > 0.5) {
        // the eddies: each drifts down at the pace of the water between slack and stream, 4.2 widths behind the one before
        // on its side; the whole wake swings with them
        float wide = 0.2 * speed * (819.2 / at.z), x = max(at.x, 0.0) / wide;
        float turn = x / 4.2 - fract(at.z * uRiverBox.w * (1.0 / 256.0)) + at.z * 0.618034;
        float grown = smoothstep(0.1, 2.6, x) * at.w;
        way = side * (0.34 * wide * grown * sin(6.2831853 * turn) * exp(-0.07 * x));
        float edge = wide * (0.42 + 0.03 * x), r2 = 0.30 * wide * (0.6 + 0.08 * x);
        for (int i = 0; i < 2; i++) {
            float ph = fract(turn + 0.5 * float(i)) - 0.5;
            vec2 o = vec2(ph * 4.2 * wide, at.y - (i == 0 ? edge : -edge)) / r2;
            float e = exp(-dot(o, o)) * grown * exp(-0.12 * x);
            // (its middle lies deeper: the water turns round it)
            dimple += (dir * o.x + side * o.y) * e;
            swirl += e;
        }
        dimple *= min(0.10 * speed * wide, 0.22);
    }
    // from where a texel is smaller than a pixel on, the averaged picture
    float t = smoothstep(0.10, 0.30, footprint);
    vec4 still = vec4(0.0), moved = vec4(0.0);
    if (t < 1.0) {
        still = textureLod(uRiverTex, td_wake_at(q, 8.0, vec2(0.0)), 0.0);
        moved = textureLod(uRiverTex, td_wake_at(q - way, 8.0, vec2(0.0)), 0.0);
    }
    if (t > 0.0) {
        still = mix(still, textureLod(uRiverTex, td_wake_at(q, 2.0, vec2(256.0, 1024.0)), 0.0), t);
        moved = mix(moved, textureLod(uRiverTex, td_wake_at(q - way, 2.0, vec2(256.0, 1024.0)), 0.0), t);
    }
    w.grad += fade * (still.xy * (1.0 - smoothstep(0.7, 2.0, footprint)) + dimple * (1.0 - smoothstep(0.1, 0.4, footprint)));
    float white = clamp(moved.z + 0.5 * swirl * smoothstep(1.4, 4.5, speed) * (0.25 + moved.w), 0.0, 1.0);
    if (white > 0.004) {
        // the current draws the foam out into shreds and takes them along: a pattern in the thing's own frame, so that it
        // needs no turning of world coordinates; seen from far off only its mean is left
        vec2 r = vec2(at.x - 0.8 * speed * 3.2 * uRiverBox.w, at.y - dot(way, side));
        uint salt = 400u + uint(at.z);
        r.y += 0.35 * (td_wake_noise(r * vec2(0.7, 0.9), salt) - 0.5);
        float shreds = 0.5 * td_wake_noise(r * vec2(0.9, 3.6), salt + 1u) + 0.32 * td_wake_noise(r * vec2(2.3, 7.9), salt + 2u)
                + 0.18 * td_wake_noise(r * vec2(6.1, 15.0), salt + 3u);
        float cover = smoothstep(0.62 - 0.5 * white, 0.80 - 0.5 * white, shreds) * min(1.0, 4.0 * white);
        white = mix(white, cover, smoothstep(0.0, 0.12, at.w) * (1.0 - smoothstep(0.12, 0.5, footprint)));
    }
    w.foam = fade * white;
    w.slack = fade * clamp(moved.w, 0.0, 1.0);
    return w;
}

#endif // TD_PHOTON_WAKE_INCLUDED
