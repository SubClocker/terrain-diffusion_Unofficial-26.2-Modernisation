#version 330

// Breaking waves in the look of the game's own water: its texture and tint, shaded by the wave's shape, with foam and spray.
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;   // the blocks
uniform sampler2D Sampler1;   // the foam's patterns (SurfPatterns)

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 surf;
in vec2 across;
in vec3 toEye;
in vec2 world;
in vec3 normal;
in vec3 light;
in vec3 tint;

out vec4 fragColor;

// (repeats every 256 blocks, like the coordinates it is given)
float hash(vec2 c) {
    c = mod(c, 256.0);
    uint h = uint(c.x) * 0x8da6b343u ^ uint(c.y) * 0xd8163841u;
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    return float((h ^ (h >> 15u)) & 0xffffu) / 65535.0;
}

float noise(vec2 q) {
    vec2 i = floor(q), f = q - i;
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

float lod;     // the level of the patterns whose texels are a pixel's size
float grain;   // the last foam's own light and shade, 0..1

// The patterns at a place (blocks), in the game's pixels, sixteen to the block. Each is a rank: a share d lies under d.
vec4 pattern(vec2 q) { return textureLod(Sampler1, (floor(q * 16.0) + 0.5) / 512.0, lod); }

// Where a share d of the water is white: 1 under a rank of d; far off, where a pixel holds many, the share itself.
float under(float rank, float d) {
    float w = 0.025 + 0.10 * lod;
    return smoothstep(0.0, 0.03, d) * clamp((d - rank) / (2.0 * w) + 0.5, 0.0, 1.0);
}

/*
    The foam of a mean cover at a place. Fresh it is a dense, finely holed sheet; as it ages the holes grow into an open
    net and the net into threads; on the sand and in a current it is drawn out along the way the water runs (sheet: the
    place along the shore and up the sand).
*/
float foam_at(vec2 q, vec2 sheet, float cover, float fresh, float drawn) {
    if (cover < 0.01) return 0.0;
    // thicker here, thinner there
    float d = cover * (0.45 + 0.75 * noise(q * 0.25) + 0.35 * noise(q * 0.5 + 40.0));
    d *= mix(1.0, 0.2 + 1.1 * smoothstep(0.2, 0.8, noise(sheet * vec2(0.23, 0.13))), drawn);
    d = clamp(mix(d, 1.0, smoothstep(0.82, 1.0, cover)), 0.0, 1.0);
    vec4 p = pattern(q);
    grain = p.b;
    float old = drawn > 0.0 ? mix(p.a, pattern(sheet).g, drawn) : p.a;
    return under(mix(old, p.r, fresh), d);
}

/*
    A river's surface: streaks and foam that run with it at its speed (across: its flow, blocks/s). The patterns are drawn
    out along the nearest two of sixteen directions; two copies of each, carried along for 3.2 s and faded out before they
    are put back, take turns. x streaks, y foam, z its light and shade, 0..1.
*/
vec3 running(vec2 q, float white) {
    float speed = length(across), a = atan(across.y, across.x) * (8.0 / 3.14159265), a0 = floor(a), turn = a - a0;
    float cycle = TextureMat[1].z / 3.2;
    vec3 sum = vec3(0.0);
    q = floor(q * 16.0) / 16.0;
    float d = clamp(white * (0.55 + 0.9 * noise(q * 0.5)), 0.0, 1.0);
    for (int i = 0; i < 2; i++) {
        float w = i == 0 ? 1.0 - turn : turn;
        if (w < 0.08) continue;
        float an = (a0 + float(i)) * (3.14159265 / 8.0);
        vec2 dir = vec2(cos(an), sin(an)), at = vec2(dot(q, vec2(-dir.y, dir.x)), dot(q, dir));
        for (int k = 0; k < 2; k++) {
            float t = fract(cycle + 0.5 * float(k));
            vec2 o = at - vec2(0.0, speed * (t - 0.5) * 3.2) + float(k) * vec2(13.0, 7.0) + float(i) * vec2(5.0, 11.0);
            float streak = pattern(o * vec2(0.5, 0.12)).b;
            vec4 p = pattern(o), churn = pattern(o * 0.7);
            // white water where it falls is churned froth, further on it is drawn out in the current
            float falls = smoothstep(0.75, 1.0, white);
            sum += w * (1.0 - abs(2.0 * t - 1.0)) * vec3(smoothstep(0.62, 0.95, streak), under(mix(p.g, churn.b, 0.6 * falls), d), mix(0.5 * p.b + 0.5 * streak, churn.b, falls));
        }
    }
    return sum * vec3(smoothstep(0.1, 1.6, speed), 1.0, 1.0);
}

// The game's own still water at this place.
vec4 still() {
    vec2 size = TextureMat[0].zw;
    return textureGrad(Sampler0, TextureMat[0].xy + fract(world) * size, dFdx(world) * size, dFdy(world) * size) * vec4(tint, 1.0);
}

void main() {
    vec2 a = dFdx(world), b = dFdy(world);
    lod = clamp(log2(16.0 * sqrt(max(dot(a, a), dot(b, b)))), 0.0, 5.0);
    vec4 color;
    if (surf.a > 0.85) {
        // spray: drops in the game's pixels, thick in the puff's middle and in clumps
        float seed = floor(surf.g * 255.0), cells = clamp(surf.b * 64.0, 6.0, 40.0), dense = surf.r * (1.0 - smoothstep(0.1, 1.0, dot(across, across)));
        dense *= smoothstep(0.25, 0.75, noise(across * 3.0 + 40.0 + seed));
        if (hash(floor(across * cells) + 100.0 + seed) > 0.85 * dense) discard;
        color = vec4(light * (0.86 + 0.14 * hash(floor(across * cells) + 50.0)), 0.95);
    } else if (surf.a > 0.6) {
        vec3 run = running(world, surf.r * TextureMat[1].w);
        run.xy *= surf.g;
        float c = max(0.36 * run.x, run.y);
        // (the game draws the water itself where nothing is)
        if (c < 0.03) discard;
        vec4 water = still();
        color = vec4(mix(water.rgb * light, light * (0.72 + 0.27 * smoothstep(0.15, 0.85, run.z)), c), mix(water.a, 1.0, c));
    } else {
        vec3 n = normalize(normal), v = normalize(toEye);
        if (dot(n, v) < 0.0) n = -n;
        bool sand = surf.a > 0.52;
        float fresh, drawn = 0.0, wet = 1.0;
        if (sand) {
            // the edge of what is wet, in small tongues between the paths that tell it; the sand dries from there
            vec2 q = floor(across * 16.0) / 16.0;
            wet = 8.0 * surf.g - 4.0 + 0.55 * (noise(vec2(q.x * 0.8, 3.0)) - 0.5) + 0.30 * (noise(q * vec2(2.3, 1.1) + 20.0) - 0.5);
            if (wet < 0.0) discard;
            wet = smoothstep(0.0, 1.2, wet);
            fresh = smoothstep(0.35, 0.85, surf.r);
            drawn = 1.0 - 0.6 * fresh;
        } else {
            fresh = smoothstep(0.30, 0.85, surf.g);
        }
        // how far the surf's own look goes: at its borders this is the game's water
        float own = sand ? 1.0 : smoothstep(0.0, 0.16, surf.a);
        vec4 water = still();
        // faces lean away from the sky's light and let the light behind them through where they are thin
        float up = 1.0 - 0.5 * length(n.xz), thick = 4.0 * surf.b;
        float steep = 1.0 - smoothstep(0.5, 0.95, n.y), shine = pow(1.0 - max(dot(n, v), 0.0), 4.0);
        float air = sand ? 0.0 : surf.g;
        vec3 lit = water.rgb * light * mix(1.0, up, 0.9);
        lit = mix(lit, light * vec3(0.30, 0.68, 0.62), max(0.55 * steep * clamp(1.0 - 0.25 * thick, 0.0, 1.0), 0.45 * (1.0 - steep) * (1.0 - smoothstep(0.3, 3.0, thick))));
        lit = mix(lit, light * vec3(0.52, 0.76, 0.74), 0.5 * air);
        // from the film on the sand, which only darkens it and shines, to water that hides the ground
        float deep = smoothstep(0.0, 1.5, thick);
        float still_water = sand ? 1.0 : 1.0 - smoothstep(0.18, 0.24, surf.a);   // (a wave's lip is thin, but clear water)
        lit = mix(lit, vec3(0.02, 0.03, 0.04) * light, still_water * (1.0 - smoothstep(0.0, 0.6, thick)));
        lit = mix(lit, FogColor.rgb, mix(0.7, 0.35, deep) * shine);
        float alpha = mix(0.30 + 0.35 * shine, water.a, deep);
        alpha = mix(alpha, 0.92, max(0.6 * air * deep, 0.7 * steep));
        alpha *= wet;
        lit = mix(water.rgb * light, lit, own);
        alpha = mix(water.a, alpha, own);
        float foam = surf.r * TextureMat[1].w;
        if (foam > 0.01) {
            float c = foam_at(world, across, foam, fresh, drawn);
            // the roller: froth in clots that tumble with the wave (across: the way along the shore and over the wave)
            float roll = smoothstep(0.66, 0.95, foam);
            if (roll > 0.0) {
                // the froth goes with the wave: patterns carried along for 0.6 s take turns
                float clot = 0.0, speed = sand ? 0.0 : 8.0 * clamp((surf.a - 0.25) / 0.24, 0.0, 1.0);
                for (int i = 0; i < 2; i++) {
                    float cycle = TextureMat[1].z / 0.6 + 0.5 * float(i), t = fract(cycle);
                    vec2 q = across - vec2(0.0, speed * (t - 0.5) * 0.6) + mod(floor(cycle), 16.0) * step(0.5, speed) * vec2(7.0, 3.0) + float(i) * 11.0;
                    clot += (1.0 - abs(2.0 * t - 1.0)) * pattern(q).b;
                }
                grain = mix(grain, smoothstep(0.1, 0.9, clot), roll);
                c = mix(c, 1.0 - 0.7 * smoothstep(0.22, 0.05, clot) * (1.0 - 0.7 * smoothstep(0.9, 1.0, foam)), roll);
            }
            lit = mix(lit, light * (0.74 + 0.24 * grain) * (0.84 + 0.16 * n.y), c);
            // (old foam is a thin veil)
            alpha = mix(alpha, 1.0, c * mix(0.75, 1.0, max(fresh, roll)));
        }
        color = vec4(lit, alpha);
    }
    fragColor = apply_fog(color * ColorModulator, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd,
            FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
