#version 330

// Breaking waves in the look of the game's own water: its texture and tint, shaded by the wave's shape, with foam and spray.
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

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

// (the noise repeats every 256 blocks, like the coordinates it is given: per cells of 1 / k block, w = 256 k cells)
float hash(vec2 c, float w) {
    c = mod(c, w);
    uint h = uint(c.x) * 0x8da6b343u ^ uint(c.y) * 0xd8163841u;
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    return float((h ^ (h >> 15u)) & 0xffffu) / 65535.0;
}

float hash(vec2 c) { return hash(c, 256.0); }

float noise(vec2 q, float w) {
    vec2 i = floor(q), f = q - i;
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i, w), hash(i + vec2(1.0, 0.0), w), f.x), mix(hash(i + vec2(0.0, 1.0), w), hash(i + vec2(1.0, 1.0), w), f.x), f.y);
}

float noise(vec2 q) { return noise(q, 256.0); }

// Distance from the edges of a cellular pattern: foam breaks up into a net of lines.
float cells(vec2 q) {
    vec2 i = floor(q), f = q - i;
    float f1 = 8.0, f2 = 8.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 o = vec2(x, y), r = o + vec2(hash(i + o), hash(i + o + 71.0)) - f;
            float d = dot(r, r);
            if (d < f1) { f2 = f1; f1 = d; } else if (d < f2) f2 = d;
        }
    }
    return sqrt(f2) - sqrt(f1);
}

// The foam's cover at a place for a mean cover of density: a sheet, then a net round holes, then shreds, in patches.
float shreds(vec2 p, float density) {
    if (density < 0.01) return 0.0;
    float n1 = noise(p), n3 = noise(p * 3.0), large = 0.55 * noise(p * 0.25 + 0.2, 64.0) + 0.45 * noise(p * 0.5 + 0.3 * n1, 128.0);
    float d = clamp(density * (0.16 + 0.55 * mix(n1, n3, 0.35) + 1.5 * smoothstep(0.25, 0.80, large)), 0.0, 1.0);
    d = mix(d, 1.0, smoothstep(0.82, 1.0, density));
    d *= mix(smoothstep(0.18, 0.62, 0.6 * n3 + 0.4 * n1), 1.0, smoothstep(0.15, 0.6, d));
    vec2 warp = 1.5 * vec2(n1, noise(p + 31.0)) + 0.55 * vec2(n3, noise(p * 2.0 + 57.0));
    float e = cells(p * 2.0 + warp), cover = min(e, 0.45 * e + 0.45 * cells(p * 5.0 + 2.0 * warp) + 0.10);
    float t = 0.27 * pow(-log(max(1.0 - 0.97 * d, 0.03)), 0.74);
    return (1.0 - smoothstep(t - 0.07, t + 0.07, cover)) * smoothstep(0.0, 0.05, d);
}

/*
    A river's surface: streaks and foam that run with it at its speed (across: its flow, blocks/s). Two patterns, each
    carried along for 3.2 s and faded out before it is put back, take turns. x streaks, y foam, 0..1.
*/
vec2 running(vec2 px, float white) {
    float speed = length(across);
    vec2 dir = across / max(speed, 0.01), sum = vec2(0.0);
    float cycle = TextureMat[1].z / 3.2;
    for (int i = 0; i < 2; i++) {
        float t = fract(cycle + 0.5 * float(i)), w = 1.0 - abs(2.0 * t - 1.0);
        vec2 q = px - across * (t - 0.5) * 3.2 + float(i) * 37.0;
        // drawn out along the flow
        float s = 0.0, m = 0.0;
        for (int k = -3; k <= 3; k++) {
            vec2 o = dir * float(k);
            s += noise((q + o * (0.18 + 0.09 * speed)) * 3.0);
            m += noise((q + o * 0.62) * 2.0);
        }
        float want = white * mix(0.15 + 1.25 * smoothstep(0.34, 0.66, m / 7.0), 1.25, smoothstep(0.80, 0.97, white));
        sum += w * vec2(smoothstep(0.55, 0.68, s / 7.0), shreds(q, want));
    }
    return sum * vec2(smoothstep(0.1, 1.6, speed), 1.0);
}

void main() {
    bool spray = surf.a > 0.85;
    vec3 n = normalize(normal), v = normalize(toEye);
    // the game's pixels: sixteen to the block
    vec2 px = floor(world * 16.0) / 16.0;
    vec4 color;
    if (spray) {
        // drops in the game's pixels, thick in the puff's middle and in clumps
        float seed = floor(surf.g * 255.0), cells = clamp(surf.b * 64.0, 6.0, 40.0), a = surf.r * (1.0 - smoothstep(0.1, 1.0, dot(across, across)));
        a *= smoothstep(0.25, 0.75, noise(across * 3.0 + 40.0 + seed));
        if (hash(floor(across * cells) + 100.0 + seed) > 0.85 * a) discard;
        color = vec4(light * (0.86 + 0.14 * hash(floor(across * cells) + 50.0)), 0.95);
    } else if (surf.a > 0.6) {
        vec2 run = running(px, surf.r * TextureMat[1].w) * surf.g;
        float c = max(0.36 * run.x, run.y);
        // (the game draws the water itself where nothing is)
        if (c < 0.03) discard;
        vec4 water = textureLod(Sampler0, TextureMat[0].xy + fract(world) * TextureMat[0].zw, 0.0) * vec4(tint, 1.0);
        color = vec4(mix(water.rgb * light, light * (0.86 + 0.14 * noise(px * 4.0)), c), mix(water.a, 1.0, c));
    } else {
        vec2 uv = TextureMat[0].xy + fract(world) * TextureMat[0].zw;
        vec4 water = textureLod(Sampler0, uv, 0.0) * vec4(tint, 1.0);
        if (dot(n, v) < 0.0) n = -n;
        // faces lean away from the sky's light and let the light behind them through where they are thin
        float up = 1.0 - 0.5 * length(n.xz), thin = 1.0 - surf.b;
        vec3 lit = water.rgb * light * mix(1.0, up, 0.9);
        float steep = 1.0 - smoothstep(0.5, 0.95, n.y);
        lit = mix(lit, light * vec3(0.30, 0.68, 0.62), 0.55 * steep * thin);
        float shine = pow(1.0 - max(dot(n, v), 0.0), 4.0);
        lit = mix(lit, FogColor.rgb, 0.35 * shine);
        lit = mix(lit, light * vec3(0.52, 0.76, 0.74), 0.5 * surf.g);
        float alpha = mix(water.a, 0.92, max(0.6 * surf.g, 0.7 * steep));
        // the film on the sand: hardly any water, but the sand is dark and shines
        float film = 1.0 - smoothstep(0.027, 0.034, surf.b);
        lit = mix(lit, mix(vec3(0.02, 0.03, 0.04) * light, FogColor.rgb, 0.7 * shine), film);
        alpha = mix(alpha, 0.30 + 0.35 * shine, film);
        float foam = surf.r * TextureMat[1].w;
        if (foam > 0.01) {
            float c = shreds(px, foam), grain = noise(px * 4.0);
            // the roller: froth in clots that tumble with the wave (across: the way along the shore and over the wave)
            float roll = smoothstep(0.66, 0.95, foam);
            if (roll > 0.0) {
                // the froth goes with the wave: patterns carried along for 0.6 s take turns
                float clot = 0.0, speed = 8.0 * clamp((surf.a - 0.25) / 0.24, 0.0, 1.0);
                for (int i = 0; i < 2; i++) {
                    float c = TextureMat[1].z / 0.6 + 0.5 * float(i), t = fract(c);
                    vec2 q = floor((across - vec2(0.0, speed * (t - 0.5) * 0.6)) * 16.0) / 16.0 + mod(floor(c), 16.0) * step(0.5, speed) * vec2(7.0, 3.0) + float(i) * 41.0;
                    clot += (1.0 - abs(2.0 * t - 1.0)) * (0.30 * noise(q * 2.0) + 0.35 * noise(q * 5.0 + 13.0) + 0.35 * noise(q * 11.0 + 29.0));
                }
                grain = mix(grain, smoothstep(0.25, 0.70, clot), roll);
                c = mix(c, 1.0 - 0.7 * smoothstep(0.34, 0.24, clot), roll);
            }
            lit = mix(lit, light * (0.74 + 0.24 * grain) * (0.84 + 0.16 * n.y), c);
            alpha = mix(alpha, 1.0, c);
        }
        color = vec4(lit, alpha);
    }
    fragColor = apply_fog(color * ColorModulator, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd,
            FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
