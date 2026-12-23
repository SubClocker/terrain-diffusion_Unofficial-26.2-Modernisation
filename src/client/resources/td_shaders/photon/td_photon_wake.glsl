/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The water round what stands in a river: the standing waves, white water and slack the mod works out for the things around
    the player (WakeField, WakeWaves: still pictures, as such waves stand still while the water runs through them), and what
    moves in them: the eddies that break off left and right in turn and drift down the wake.

    All of it lies in the river texture (uRiverWakeTex, 1024 x 1536), so that no further texture unit is needed:
      rows    0..1023  8 texels a block, 128 x 128 blocks, a block's place in it being its coordinates modulo 128:
                       slope x, slope z, white water 0..1, how much slower than the river the water is 0..1
      rows 1024..1279  from the left: the river itself (td_photon_river.glsl), 1 texel a block; the same as above averaged to
                       2 texels a block; 2 texels a block: how far behind the nearest thing and beside its middle one is
                       (blocks), its eddies' beat (a whole number of turns of the clock), how much that counts 0..1;
                       2 texels a block: that thing's width (blocks), the speed of the water that comes to it (blocks/s), how
                       high the surface stands over still water at the texel's north-west corner (blocks), how far
                       the square has faded in 0..1
      rows 1280..1535  from the left: the falls of the river (td_photon_fall.glsl), 1 texel a block; from texel 512 on what the
                       sea does in each column (td_photon_lee.glsl), 1 texel a block
*/
#if !defined TD_PHOTON_WAKE_INCLUDED
#define TD_PHOTON_WAKE_INCLUDED

uniform vec4 uWakeBox;   // the camera's block modulo 128 (xy), how far from the camera the picture holds (z, blocks; 0: none), 0

struct TdWake {
    vec2 grad;     // slopes (x, z)
    float foam;    // 0..1
    float slack;   // 0..1
    vec2 relief;   // slope of the foam's lumps
    float light;   // how bright they are
    float air;     // bubbles in the water, 0..1
    float near;    // in some thing's wake or right beside it, 0..1
    float loose;   // how much of the foam here is no one thing's (where one's wake runs into another's), 0..1: the river's own pattern is for that,
    float cover;   // and how much there is of it, 0..1
};

vec2 td_wake_at(vec2 q, float per, vec2 corner) {
    q -= 128.0 * floor(q * (1.0 / 128.0));
    return (corner + clamp(q * per, 0.5, 128.0 * per - 0.5)) * TD_WAKE_TEXEL;
}

// Value noise and its gradient (yz).
vec3 td_wake_noise(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    ivec2 c = ivec2(i);
    vec2 u = f * f * (3.0 - 2.0 * f), du = 6.0 * f * (1.0 - f);
    float a = td_foam_hash(c, salt), b = td_foam_hash(c + ivec2(1, 0), salt);
    float d = td_foam_hash(c + ivec2(0, 1), salt), e = td_foam_hash(c + ivec2(1, 1), salt), k = a - b - d + e;
    return vec3(a + (b - a) * u.x + (d - a) * u.y + k * u.x * u.y, du * (vec2(b - a, d - a) + k * u.yx));
}

/*
    White water of mean cover much at r (blocks along and across the current, in the frame of the thing it comes from and
    riding on the water): x its opacity, y how bright its lumps are, zw the slope of them. Where it is dense it is a cushion
    of bubbles, where it thins out a torn veil the water shows through.
*/
vec4 td_wake_foam(vec2 r, vec2 cells, float much, float footprint, uint salt) {
    // (pushed to and fro and round: the water churns, no line in it stays straight)
    vec3 churn = td_wake_noise(r * vec2(0.55, 0.75), salt), curl = td_wake_noise(r * vec2(1.3, 1.6) + 7.3, salt + 5u);
    r += vec2(0.30 * churn.z - 0.12 * curl.z, 0.45 * (churn.x - 0.5) - 0.22 * churn.y + 0.10 * curl.y);
    vec3 a = td_wake_noise(r * cells, salt + 1u), b = td_wake_noise(r * cells * 2.3 + 0.37 * a.x, salt + 2u);
    vec3 c = td_wake_noise(r * cells * 5.3 + 0.7 * b.x, salt + 3u), d = vec3(0.5, 0.0, 0.0);
    float near = 1.0 - smoothstep(0.02, 0.10, footprint);
    if (near > 0.0) d = mix(d, td_wake_noise(r * vec2(17.0, 23.0) + b.x, salt + 4u), near);
    float n = 0.42 * a.x + 0.28 * b.x + 0.18 * c.x + 0.12 * d.x, t = 0.74 - 0.56 * much;
    float body = smoothstep(t - 0.10, t + 0.24, n);
    // (holes of its own size in the dense part, threads in the thin one)
    float lace = mix(1.0, smoothstep(0.30, 0.62, 0.55 * c.x + 0.45 * d.x), 0.75 * (1.0 - body) * (0.3 + 0.7 * near));
    float opaque = body * lace * mix(0.55, 1.0, smoothstep(0.15, 0.7, much)) * smoothstep(0.0, 0.06, much);
    float lump = 0.45 * b.x + 0.35 * c.x + 0.20 * d.x;
    vec2 slope = (0.10 * b.yz * 2.3 + 0.07 * c.yz * 5.3) * cells * 0.45 + near * 0.012 * d.yz * vec2(17.0, 23.0);
    return vec4(opaque, 0.72 + 0.56 * lump, slope * opaque);
}

/*
    Behind a thing in slow water (under 1.5 m/s) the waves are too short for the picture's texels (0.64 v^2 blocks): Kelvin's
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
    TdWake w = TdWake(vec2(0.0), 0.0, 0.0, vec2(0.0), 1.0, 0.0, 0.0, 0.0, 0.0);
    float fade = uWakeBox.z > 0.0 ? 1.0 - smoothstep(0.8 * uWakeBox.z, uWakeBox.z, length(scene_xz)) : 0.0;
    if (fade <= 0.0) return w;
    vec2 q = uWakeBox.xy + cameraPositionFract.xz + scene_xz;
    vec4 at = textureLod(uRiverWakeTex, td_wake_at(q, 2.0, vec2(512.0, 1024.0)), 0.0);
    if (at.w <= 0.0) return w;   // (nothing stands near here)
    vec2 part = q - 128.0 * floor(q * (1.0 / 128.0));
    // (a texel holds one thing's numbers, the next perhaps another's: no mean of the two. How much they count runs on smoothly)
    ivec2 cell = min(ivec2(part * 2.0), ivec2(255));
    vec4 own = texelFetch(uRiverWakeTex, ivec2(768, 1024) + cell, 0);
    vec2 off = part - 0.5 * vec2(cell) - 0.25;
    at.xyz = texelFetch(uRiverWakeTex, ivec2(512, 1024) + cell, 0).xyz + vec3(dot(off, dir), dot(off, vec2(-dir.y, dir.x)), 0.0);
    fade *= own.w;
    if (fade <= 0.0) return w;
    vec2 side = vec2(-dir.y, dir.x), way = vec2(0.0), dimple = vec2(0.0);
    vec2 turned_by = vec2(0.0);   // how far the eddies have turned the foam from where the stream alone had taken it
    float swirl = 0.0, rolled = 0.0;
    float wide = max(own.x, 0.1);
    if (own.y < 3.4 && at.w > 0.01 && at.z > 0.5) {
        vec2 g = td_wake_short(at.x + 0.5 * wide, at.y, wide, 0.5 * own.y, footprint);
        w.grad = (dir * g.x + side * g.y) * (fade * smoothstep(0.0, 0.2, at.w) * (1.0 - smoothstep(2.4, 3.4, own.y)));
    }
    // (an eddy fades out where it is seen less than four pixels wide, and is gone at two)
    float x = max(at.x, 0.0) / wide, r2 = 0.36 * wide * (0.7 + 0.08 * x), seen = 1.0 - smoothstep(0.5, 1.0, footprint / r2);
    bool eddies = at.w > 0.01 && at.x > -1.0 && at.z > 0.5 && seen > 0.0;
    if (eddies) {
        // the eddies: each drifts down at the pace of the water between slack and stream, 4.2 widths behind the one before
        // on its side; the whole wake swings with them
        float turn = x / 4.2 - fract(at.z * uRiverBox.w * (1.0 / 256.0)) + at.z * 0.618034;
        float grown = smoothstep(0.1, 2.6, x) * at.w * seen;
        way = side * (0.34 * wide * grown * sin(6.2831853 * turn) * exp(-0.07 * x));
        float edge = wide * (0.42 + 0.03 * x);
        for (int i = 0; i < 2; i++) {
            float ph = fract(turn + 0.5 * float(i)) - 0.5;
            vec2 o = vec2(ph * 4.2 * wide, at.y - (i == 0 ? edge : -edge)) / r2;
            float e = exp(-dot(o, o)) * grown * exp(-0.12 * x);
            // (its middle lies deeper: the water turns round it)
            dimple += (dir * o.x + side * o.y) * e;
            swirl += e;
            // what floats is rolled up in it: an arm that winds in, turning as the eddy drifts
            if (e > 0.02) {
                float r = length(o), turned = atan(o.y, o.x) * (i == 0 ? 1.0 : -1.0) + 3.4 * r + 1.5 * x;
                float arm = 0.5 + 0.5 * cos(turned);
                rolled += arm * arm * arm * smoothstep(0.05, 0.35, r) * e;
                float th = (i == 0 ? -2.4 : 2.4) * e, cs = cos(th), sn = sin(th);
                turned_by += (vec2(cs * o.x - sn * o.y, sn * o.x + cs * o.y) - o) * r2;
            }
        }
        dimple *= min(0.26 + 0.10 * speed * wide, 0.44) * smoothstep(0.2, 0.8, speed);
        // the edge between slack and stream: a sharp crease
        float o = (abs(at.y - dot(way, side)) - 0.5 * wide * (1.0 + 0.06 * x)) / (0.05 + 0.02 * wide * (1.0 + x));
        dimple -= side * (sign(at.y) * 0.50 * o * exp(-o * o) * smoothstep(-0.6, 0.1, x) * exp(-0.22 * x) * at.w * seen * smoothstep(0.3, 1.0, speed));
    }
    // from where a texel is smaller than a pixel on, the averaged picture
    float t = smoothstep(0.10, 0.30, footprint);
    vec4 still = vec4(0.0), mean = textureLod(uRiverWakeTex, td_wake_at(q - way, 2.0, vec2(256.0, 1024.0)), 0.0), moved = mean;
    if (t < 1.0) still = textureLod(uRiverWakeTex, td_wake_at(q, 8.0, vec2(0.0)), 0.0);
    if (eddies) {
        if (t < 1.0) moved = mix(textureLod(uRiverWakeTex, td_wake_at(q - way, 8.0, vec2(0.0)), 0.0), mean, t);
        if (t > 0.0) still = mix(still, textureLod(uRiverWakeTex, td_wake_at(q, 2.0, vec2(256.0, 1024.0)), 0.0), t);
    } else {
        still = moved = mix(still, mean, t);
    }
    w.grad += fade * (still.xy * (1.0 - smoothstep(0.7, 2.0, footprint)) + dimple * (1.0 - smoothstep(0.1, 0.4, footprint)));
    // (the bubbles in the water: the foam's mean round about, where there is much of it)
    w.air = fade * smoothstep(0.25, 0.95, mean.z);
    float white = clamp(moved.z + 0.5 * swirl * smoothstep(0.7, 4.0, speed) * (0.3 + moved.w) + 0.55 * rolled * smoothstep(0.4, 1.4, speed) * (1.0 - moved.z), 0.0, 1.0);
    if (white > 0.004) {
        // a pattern in the thing's own frame, so that it needs no turning of world coordinates: the stream takes the shreds
        // along; right behind the thing they turn slowly in the slack. Seen from far off only the mean is left.
        vec2 r = vec2(at.x, at.y - dot(way, side)) + turned_by;
        uint salt = 400u + 12u * uint(at.z);
        float stay = smoothstep(0.55, 0.95, moved.w), run = 3.2 * uRiverBox.w * own.y;   // (one speed for all of a wake: it must not shear)
        vec4 f = vec4(0.0);
        if (stay < 1.0) f += (1.0 - stay) * td_wake_foam(vec2(r.x - 0.8 * run, r.y), vec2(1.5, 2.3), white, footprint, salt);
        if (stay > 0.0) f += stay * td_wake_foam(vec2(r.x - 0.12 * run, r.y), vec2(2.0, 2.6), white, footprint, salt + 6u);
        float plain = smoothstep(0.12, 0.5, footprint), whose = smoothstep(0.0, 0.12, at.w);
        // (the clock starts anew every 14 minutes)
        plain = max(plain, 1.0 - smoothstep(0.0, 0.3, min(uRiverBox.w, 256.0 - uRiverBox.w)));
        // (the mean of td_wake_foam)
        f = mix(f, vec4(min(1.3 * white * white, 0.95), 1.0, 0.0, 0.0), plain);
        w.loose = 1.0 - whose;
        w.cover = fade * min(1.3 * white * white, 0.95);
        white = f.x * whose;
        w.light = f.y;
        w.relief = fade * whose * (dir * f.z + side * f.w);
    }
    w.foam = fade * white;
    w.slack = fade * clamp(moved.w, 0.0, 1.0);
    w.near = fade * smoothstep(0.0, 0.5, at.w);
    return w;
}

// How high the surface stands at a block's corner over still water (blocks); for the vertices of the water's faces.
float td_wake_heave(vec3 world_pos) {
    if (uWakeBox.z <= 0.0) return 0.0;
    // (a corner lies on whole blocks: rounded, it is exact where world_pos is not)
    vec2 o = floor(world_pos.xz + 0.5) - vec2(cameraPositionInt.xz);
    float fade = 1.0 - smoothstep(0.8 * uWakeBox.z, uWakeBox.z, length(o));
    if (fade <= 0.0) return 0.0;
    vec2 q = uWakeBox.xy + o;
    q -= 128.0 * floor(q * (1.0 / 128.0));
    vec2 high = texelFetch(uRiverWakeTex, ivec2(768, 1024) + ivec2(q + 0.5) * 2, 0).zw;
    return fade * high.x * high.y;
}

#endif // TD_PHOTON_WAKE_INCLUDED
