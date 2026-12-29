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
      rows 1280..1535  1 texel a block, from the left: the falls of the river (td_photon_fall.glsl); from texel 256 on the sea's
                       bed (its depth, its colour) and from texel 512 on what the sea does in each column (td_photon_lee.glsl)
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
};

vec2 td_wake_at(vec2 q, float per, vec2 corner) {
    q -= 128.0 * floor(q * (1.0 / 128.0));
    return (corner + clamp(q * per, 0.5, 128.0 * per - 0.5)) * TD_WAKE_TEXEL;
}

// Value noise and its gradient (yz). (The white water needs it a dozen times a pixel: its four corners' numbers are made
// at once, with fewer multiplications than td_foam_hash has.)
vec3 td_wake_noise(vec2 q, uint salt) {
    vec2 i = floor(q), f = q - i;
    // (the salt is added, not mixed in bit by bit: else a cell's far corner were not the next one's near corner, and the noise cut there)
    uint x = uint(int(i.x)) * 0x8da6b343u + salt * 0xcb1ab31fu, y = uint(int(i.y)) * 0xd8163841u;
    vec2 u = f * f * (3.0 - 2.0 * f), du = 6.0 * f * (1.0 - f);
    uvec4 h = uvec4(x, x + 0x8da6b343u, x, x + 0x8da6b343u) + uvec4(y, y, y + 0xd8163841u, y + 0xd8163841u);
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h ^= h >> 13u;
    vec4 at = vec4(h & 0xffffffu) * (1.0 / 16777215.0);
    float k = at.x - at.y - at.z + at.w;
    return vec3(at.x + (at.y - at.x) * u.x + (at.z - at.x) * u.y + k * u.x * u.y, du * (at.yz - at.x + k * u.yx));
}

/*
    White water of mean cover much at r (blocks along and across the current, in the frame of the thing it comes from and
    riding on the water): x its opacity, y how bright its lumps are, zw the slope of them. Where it is dense it is a cushion
    of bubbles with holes, where it thins out a veil the water shows through, and at last threads along the current.
*/
vec4 td_wake_foam(vec2 r, vec2 cells, float much, float footprint, uint salt) {
    // (each size only where a pixel can show it)
    float near = 1.0 - smoothstep(0.02, 0.08, footprint), fine = 1.0 - smoothstep(0.08, 0.20, footprint), thin = 1.0 - smoothstep(0.12, 0.40, much);
    // (pushed to and fro and round: the water churns, no line in it stays straight)
    vec3 a = vec3(0.0), c = vec3(0.5, 0.0, 0.0), d = c, churn = td_wake_noise(r * vec2(0.55, 0.75), salt);
    vec2 push = vec2(0.30 * churn.z, 0.45 * (churn.x - 0.5) - 0.22 * churn.y);
    if (fine > 0.0 && thin < 1.0) {
        vec3 curl = td_wake_noise(r * vec2(1.3, 1.6) + 7.3, salt + 5u);
        push += fine * (1.0 - thin) * vec2(-0.12 * curl.z, 0.10 * curl.y);
    }
    r += push * (1.0 - 0.5 * thin);
    if (thin < 1.0) a = td_wake_noise(r * cells, salt + 1u);
    if (thin > 0.0) a = mix(a, td_wake_noise(r * vec2(0.42, 2.9), salt + 1u), thin);
    vec3 b = td_wake_noise(r * cells * 2.3 + 0.37 * a.x, salt + 2u);
    if (fine > 0.0) c = mix(c, td_wake_noise(r * cells * 5.3 + 0.7 * b.x, salt + 3u), fine);
    if (near > 0.0) d = mix(d, td_wake_noise(r * vec2(17.0, 23.0) + b.x, salt + 4u), near);
    float n = dot(vec4(a.x, b.x, c.x, d.x), mix(vec4(0.42, 0.28, 0.18, 0.12), vec4(0.58, 0.20, 0.13, 0.09), thin)), t = 0.84 - 0.68 * much;
    float body = smoothstep(t - 0.10, t + 0.30, n);
    // (holes of its own size in the dense part, threads in the thin one: without the holes it lies on the water like paper)
    float lace = mix(1.0, smoothstep(0.30, 0.62, 0.55 * c.x + 0.45 * d.x), mix(0.42, 0.80, 1.0 - body) * (0.6 + 0.4 * near));
    // (round it a rim of single bubbles, half transparent)
    float rim = 0.24 * smoothstep(t - 0.20, t + 0.06, n), opaque = 1.0 - (1.0 - rim) * (1.0 - body * lace);
    opaque *= mix(0.5, 1.0, smoothstep(0.12, 0.6, much)) * smoothstep(0.0, 0.06, much);
    float lump = 0.45 * b.x + 0.35 * c.x + 0.20 * d.x;
    vec2 slope = (0.10 * b.yz * 2.3 + 0.06 * c.yz * 5.3) * cells * 0.45 + near * 0.012 * d.yz * vec2(17.0, 23.0);
    return vec4(opaque, 0.52 + 0.68 * lump, slope * opaque);
}

// How much of the water it covers on the mean.
float td_wake_foam_mean(float much) {
    return min(1.5 * much * much * sqrt(much), 0.30 + 0.53 * much);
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

// The foam's pattern of the thing that at tells of (along and across from it, its beat), in water that comes to it at v
// (blocks/s): in the thing's own frame, so that it needs no turning of world coordinates. The stream takes the shreds along;
// right behind the thing (stay 1) they turn slowly in the slack.
vec4 td_wake_shreds(vec3 at, float v, float white, float stay, float footprint) {
    uint salt = 400u + 12u * uint(at.z);
    float run = 3.2 * uRiverBox.w * v;   // (one speed for all of a wake: it must not shear)
    vec4 f = vec4(0.0);
    if (stay < 1.0) f += (1.0 - stay) * td_wake_foam(vec2(at.x - 0.8 * run, at.y), vec2(1.5, 2.3), white, footprint, salt);
    if (stay > 0.0) f += stay * td_wake_foam(vec2(at.x - 0.12 * run, at.y), vec2(2.0, 2.6), white, footprint, salt + 6u);
    return f;
}

TdWake td_wake(vec2 scene_xz, vec2 dir, float speed, float footprint) {
    TdWake w = TdWake(vec2(0.0), 0.0, 0.0, vec2(0.0), 1.0, 0.0, 0.0);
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
    vec4 mine = texelFetch(uRiverWakeTex, ivec2(512, 1024) + cell, 0);
    at.xyz = mine.xyz + vec3(dot(off, dir), dot(off, vec2(-dir.y, dir.x)), 0.0);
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
    // (an eddy rolls up the white water there is; where there is none it stays clear)
    float fed = clamp(0.05 + 3.0 * mean.z, 0.0, 1.0);
    float white = clamp(moved.z + fed * (0.5 * swirl * smoothstep(0.7, 4.0, speed) * (0.3 + moved.w) + 0.55 * rolled * smoothstep(0.4, 1.4, speed) * (1.0 - moved.z)), 0.0, 1.0);
    if (white > 0.03) {
        // (seen from far off only the mean of the pattern is left; and the clock starts anew every 14 minutes)
        float plain = smoothstep(0.10, 0.36, footprint), stay = smoothstep(0.62, 0.88, moved.w);
        plain = max(plain, 1.0 - smoothstep(0.0, 0.3, min(uRiverBox.w, 256.0 - uRiverBox.w)));
        vec4 f = vec4(0.0);
        if (plain < 1.0) {
            f = td_wake_shreds(vec3(at.xy + vec2(0.0, -dot(way, side)) + turned_by, at.z), own.y, white, stay, footprint);
            // Where one wake runs into the next, the one's pattern goes over into the other's within half a block: cut off, it
            // would end in a straight line. (WakeField.tile: in the texels along such a border hardly anything counts.)
            if (mine.w < 0.0015) {
                vec2 c = part * 2.0 - 0.5, k = fract(c);
                vec4 share = vec4((1.0 - k.x) * (1.0 - k.y), k.x * (1.0 - k.y), (1.0 - k.x) * k.y, k.x * k.y), beat;
                int next = -1;
                for (int i = 0; i < 4; i++) {
                    ivec2 there = ivec2(floor(c)) + ivec2(i & 1, i >> 1) & 255;
                    beat[i] = texelFetch(uRiverWakeTex, ivec2(512, 1024) + there, 0).z;
                    // (0: the texel is nobody's)
                    if (beat[i] != mine.z && beat[i] > 0.0 && (next < 0 || share[i] > share[next])) next = i;
                }
                if (next >= 0) {
                    float much = dot(share, vec4(equal(beat, vec4(beat[next])))), rest = dot(share, vec4(equal(beat, vec4(mine.z))));
                    ivec2 there = ivec2(floor(c)) + ivec2(next & 1, next >> 1);
                    vec2 from = part - 0.5 * vec2(there) - 0.25;
                    vec4 other = texelFetch(uRiverWakeTex, ivec2(512, 1024) + (there & 255), 0);
                    other.xy += vec2(dot(from, dir), dot(from, side));
                    f = mix(f, td_wake_shreds(other.xyz, texelFetch(uRiverWakeTex, ivec2(768, 1024) + (there & 255), 0).y, white, stay, footprint), much / max(much + rest, 1e-3));
                }
            }
        }
        f = mix(f, vec4(td_wake_foam_mean(white), 0.88, 0.0, 0.0), plain);
        white = f.x;
        w.light = f.y;
        w.relief = fade * (dir * f.z + side * f.w);
    }
    w.foam = fade * white;
    w.slack = fade * clamp(moved.w, 0.0, 1.0);
    w.near = fade * smoothstep(0.0, 0.5, at.w);
    return w;
}

// How high the surface stands at a block's corner over still water (blocks); for the vertices of the water's faces.
float td_wake_heave(vec3 world_pos) {
    if (uWakeBox.z <= 0.0) return 0.0;
    // (from the camera's block, rounded, as a corner lies on whole blocks. By way of cameraPosition, which is in world_pos:
    // Iris shifts that one beyond 30,000 blocks, but not cameraPositionInt)
    vec2 o = floor(world_pos.xz - cameraPosition.xz + cameraPositionFract.xz + 0.5);
    float fade = 1.0 - smoothstep(0.8 * uWakeBox.z, uWakeBox.z, length(o));
    if (fade <= 0.0) return 0.0;
    vec2 q = uWakeBox.xy + o;
    q -= 128.0 * floor(q * (1.0 / 128.0));
    vec2 high = texelFetch(uRiverWakeTex, ivec2(768, 1024) + ivec2(q + 0.5) * 2, 0).zw;
    return fade * high.x * high.y;
}

#if defined PROGRAM_GBUFFERS_WATER && defined fsh
/*
    The back of a raised wave falls away from the viewer: what the game draws there is the underside of the water's faces
    (they are there for who dives), seen through the wave before it. Such a pixel (p: scene, blocks) is left out where the
    river goes on towards the eye until the way there has come out of any wave: beside a bank the water may stand higher than
    the land, and there the underside is what shuts it.
*/
bool td_wake_behind(vec3 p) {
    if (uWakeBox.z <= 0.0 || uRiverBox.z <= 0.0) return false;
    vec3 out_of = cross(dFdx(p), dFdy(p));
    // (a raised face never stands steeper than this; the side of a step in the water does)
    if (p.y >= 0.0 || out_of.y >= -0.3 * length(out_of) || td_surf_on()) return false;
    vec3 way = gbufferModelViewInverse[3].xyz - p;
    way /= max(length(way.xz), 1e-3);
    vec2 at = cameraPositionFract.xz + p.xz - uRiverBox.xy;
    // (a texel's mean is one only where the river has all four blocks round about; three blocks are half the longest wave)
    for (int i = 0; i < 4; i++) {
        if (td_river_texel((at + way.xz * float(i)) / uRiverBox.z).w < 0.999) return false;
        if (way.y * float(i) > 0.5) break;
    }
    return true;
}
#endif

#endif // TD_PHOTON_WAKE_INCLUDED
