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
in vec2 drift;   // (on the sand: how far the line the running water ends in lies ahead, blocks, and which wave's line it is)
in vec3 tint;
in vec3 bed;
in float thrown;

out vec4 fragColor;

// (repeats every 256 blocks, like the coordinates it is given)
float hash(vec2 c) {
    c = mod(c, 256.0);
    uint h = uint(c.x) * 0x8da6b343u ^ uint(c.y) * 0xd8163841u;
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    return float((h ^ (h >> 15u)) & 0xffffu) / 65535.0;
}

// A sheet of falling water before the very eye is no wall but drops, the fewer the nearer it is: whether none is here.
bool open_sheet() {
    float close = 1.0 - smoothstep(0.35, 1.4, length(toEye));
    if (close <= 0.0 || surf.a > 0.52) return false;
    close *= max((1.0 - smoothstep(0.125, 0.17, surf.a)) * smoothstep(0.05, 0.11, surf.a), smoothstep(0.2, 0.5, 1.0 - abs(normalize(normal).y)));
    return hash(floor(across * 24.0) + floor(TextureMat[1].z * 12.0) * vec2(17.0, 29.0)) < 1.08 * close;
}

float noise(vec2 q) {
    vec2 i = floor(q), f = q - i;
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x), f.y);
}

// Water runs out over sand in rounded tongues that meet in notches (0 there, up to 1 between them), no two alike.
float tongues(float u, float salt) {
    u += 0.9 * noise(vec2(0.8 * u, salt));
    float i = floor(u), p = 2.0 * (u - i) - 1.0;
    return (1.0 - p * p) * mix(0.35, 1.0, hash(vec2(i, salt + 5.0)));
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
    net and the net into threads; on a wave's face the water that is drawn up it combs them (drawn; sheet: the place
    along the shore and over the wave).
*/
float foam_at(vec2 q, vec2 sheet, float cover, float fresh, float drawn) {
    if (cover < 0.01) return 0.0;
    // thicker here, thinner there; old foam lies in some places and is gone from others
    float much = 0.65 * noise(q * 0.25) + 0.35 * noise(q * 0.5 + 40.0);
    float d = cover * mix(0.15 + 1.7 * smoothstep(0.15, 0.85, much), 0.45 + 1.1 * much, fresh);
    d = clamp(mix(d, 1.0, smoothstep(0.82, 1.0, cover)), 0.0, 1.0);
    vec4 p = pattern(q);
    grain = p.b;
    float old = drawn > 0.0 ? mix(p.a, pattern(sheet).g, drawn) : p.a;
    return under(mix(old, p.r, fresh), d);
}

// Foam on the sand: soft broken patches that go up and back with the water (sheet), full of holes, thinning to a veil.
float sand_foam(vec2 sheet, float cover) {
    if (cover < 0.01) return 0.0;
    vec2 q = floor(sheet * 16.0) / 16.0;
    float much = 0.55 * noise(q * vec2(0.75, 0.40) + 9.0) + 0.45 * noise(q * vec2(2.1, 1.0) + 60.0);
    vec4 p = pattern(sheet);
    grain = p.b;
    float d = clamp(cover * 2.4 * smoothstep(0.30, 0.80, much + 0.35 * smoothstep(0.35, 0.8, cover)), 0.0, 1.0);
    return smoothstep(0.02, 0.55, d) * mix(0.18, 1.0, under(0.7 * p.r + 0.3 * p.b, 0.30 + 0.65 * d));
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
        // (a torn cloud, another for every puff, that changes as it flies)
        float seed = floor(surf.g * 255.0), cells = clamp(surf.b * 64.0, 6.0, 40.0), turn = seed * 2.399, r = length(across);
        vec2 px = floor(across * cells) / cells, q = mat2(cos(turn), sin(turn), -sin(turn), cos(turn)) * px * 1.6 + seed * vec2(3.7, 1.9);
        vec2 drift = (1.0 - surf.r) * vec2(0.9, -0.7) + 40.0;
        float n = 0.50 * noise(q + drift) + 0.28 * noise(q * 2.7 + 90.0 - drift) + 0.22 * noise(q * 7.1 + 30.0 + drift);
        if (surf.g > 0.5) {
            // (a clod of froth the roller throws up: whole, with a torn outline, darker below, its foot in the froth it lies in)
            if (length(px) > 0.16 + 1.05 * n || px.y + 0.8 * (n - 0.5) < -0.5 || hash(floor(across * cells) + 100.0 + seed * 7.0) > surf.r) discard;
            color = vec4(light * mix(0.74, 1.0, smoothstep(-0.6, 0.4, px.y + n - 0.5)), 1.0);
        } else {
        float dense = surf.r * smoothstep(0.34, 0.80, n + 0.30 * (1.0 - r) - 0.45 * r * r) * (1.0 - smoothstep(0.55, 1.0, r));
        float lot = hash(floor(across * cells) + 100.0 + seed * 7.0 + floor(surf.r * 12.0) * 31.0);
        if (lot > 0.9 * dense) discard;
        color = vec4(light * (0.86 + 0.14 * hash(floor(across * cells) + 50.0)), 0.70 + 0.25 * smoothstep(0.1, 0.6, dense));
        }
    } else if (surf.a > 0.6) {
        vec3 run = running(world, surf.r * TextureMat[1].w);
        run.xy *= surf.g;
        float c = max(0.36 * run.x, run.y);
        // (the game draws the water itself where nothing is)
        if (c < 0.03) discard;
        vec4 water = still();
        color = vec4(mix(water.rgb * light, light * (0.72 + 0.27 * smoothstep(0.15, 0.85, run.z)), c), mix(water.a, 1.0, c));
    } else {
        if (open_sheet()) discard;
        vec3 n = normalize(normal), v = normalize(toEye);
        if (dot(n, v) < 0.0) n = -n;
        bool sand = surf.a > 0.52;
        float fresh, drawn = 0.0, wet = 1.0, front = 8.0;
        if (sand) {
            // the edge of what is wet, in small tongues between the paths that tell it; the sand dries from there
            vec2 q = floor(across * 16.0) / 16.0;
            wet = 8.0 * surf.g - 4.0 + 0.55 * (noise(vec2(q.x * 0.8, 3.0)) - 0.5) + 0.30 * (noise(q * vec2(2.3, 1.1) + 20.0) - 0.5);
            if (wet < 0.0) discard;
            wet = smoothstep(0.0, 0.9, wet);
            // the line the water itself ends in, the large tongues told by the mesh, the smaller ones on them drawn here (td_photon_surf.glsl)
            float u = q.x + 23.0 * drift.y;
            front = drift.x + 0.40 * (tongues(0.62 * u, 121.0) - 0.42) + 0.15 * (tongues(2.1 * u, 122.0) - 0.42) + 0.05 * (tongues(6.7 * u, 123.0) - 0.42);
            fresh = smoothstep(0.35, 0.85, surf.r);
        } else {
            fresh = smoothstep(0.30, 0.85, surf.g);
            drawn = smoothstep(0.10, 0.40, 1.0 - n.y);
        }
        // how far the surf's own look goes: at its borders this is the game's water
        float own = sand ? 1.0 : smoothstep(0.0, 0.11, surf.a);
        vec4 water = still();
        // faces lean away from the sky's light and let the light behind them through where they are thin
        float up = 1.0 - 0.5 * length(n.xz), thick = 4.0 * surf.b * (sand ? 1.0 - exp(-3.0 * max(front, 0.0)) : 1.0);
        float steep = 1.0 - smoothstep(0.5, 0.95, n.y), shine = pow(1.0 - max(dot(n, v), 0.0), 4.0);
        float air = sand ? 0.0 : surf.g;
        // (the thrown lip: thin, but clear water, with air under it and not the ground; the mesh says where, for a wave that
        // fades out at the sheet's border has the lip's number somewhere, too)
        float lip = sand ? 0.0 : step(0.001, thrown) * (1.0 - smoothstep(0.125, 0.17, surf.a)) * smoothstep(0.05, 0.11, surf.a);
        vec3 lit = water.rgb * light * mix(1.0, up, 0.9);
        lit = mix(lit, light * vec3(0.30, 0.68, 0.62), max(0.55 * steep * clamp(1.0 - 0.25 * thick, 0.0, 1.0), 0.45 * (1.0 - steep) * (1.0 - 0.6 * lip) * (1.0 - smoothstep(0.3, 3.0, thick))));
        lit = mix(lit, light * vec3(0.52, 0.76, 0.74), 0.5 * air);
        // from the film on the sand, which only darkens it and shines, to water that hides the ground
        float deep = max(smoothstep(0.0, 1.5, thick), 0.85 * lip);
        float still_water = sand ? 1.0 : max(1.0 - smoothstep(0.18, 0.24, surf.a) - lip, 0.0);
        lit = mix(lit, vec3(0.02, 0.03, 0.04) * light, still_water * (1.0 - smoothstep(0.0, 0.6, thick)));
        // (the game's own water mirrors nothing: far off, the calm sheet does not either)
        lit = mix(lit, FogColor.rgb, mix(0.7, 0.35, deep) * shine * mix(1.0 - smoothstep(12.0, 40.0, length(toEye)), 1.0, sand ? 1.0 : steep));
        float alpha = mix(0.30 + 0.35 * shine, water.a, deep);
        // where waves break they stir up sand, in clouds that drift and tear; between them the ground shows
        vec2 qs = floor(across * 16.0) / 16.0;
        float cloud = 0.6 * noise(qs * vec2(0.30, 0.17) + 11.0) + 0.4 * noise(qs * vec2(0.83, 0.47) + 23.0);
        float sandy = sand ? 0.0 : (0.10 + 0.75 * smoothstep(0.35, 0.95, air * (0.55 + 0.9 * cloud))) * (1.0 - smoothstep(0.30, 1.35, thick)) * smoothstep(0.12, 0.34, air) * smoothstep(0.125, 0.17, surf.a) * smoothstep(0.82, 0.96, n.y);
        lit = mix(lit, light * mix(vec3(1.0), vec3(0.88, 0.96, 1.0), smoothstep(0.0, 1.2, thick)) * mix(1.08, 1.0, smoothstep(0.42, 0.1, bed.g)) * pow(max(bed, 0.45 * smoothstep(0.15, 1.1, thick) * vec3(0.21, 0.40, 0.37)), vec3(0.4545)), sandy);
        alpha = max(alpha, sandy);
        alpha = mix(alpha, 0.92, max(0.6 * air * deep, 0.7 * steep));
        // (the ground goes down in steps of a block, the water's colour evenly: the deeper, the less of the steps is seen)
        // (and less and less of that further off: the game's own water round the sheet shows its ground)
        if (!sand) alpha = max(alpha, 0.94 * smoothstep(0.6, 2.6, thick) * (1.0 - 0.6 * lip) * max(1.0 - smoothstep(20.0, 56.0, length(toEye)), step(0.001, thrown)));
        alpha *= wet;
        lit = mix(water.rgb * light, lit, own);
        alpha = mix(water.a, alpha, own);
        if (sand) {
            // wet sand is darker and shines; the water that runs over it is a clear film with the sky in its ripples
            float runs = smoothstep(0.03, 0.30, thick);
            vec2 q = floor(across * 16.0) / 16.0;
            float ripple = noise(q * vec2(1.1, 2.9) + 30.0) * 0.6 + noise(q * vec2(3.1, 6.3) + 70.0) * 0.4;
            float sheen = wet * (0.10 + 0.60 * shine + runs * (0.06 + 0.30 * smoothstep(0.50, 0.80, ripple)));
            // (it shines where the water has just left it; then it drinks the film, and is only dark)
            sheen *= 0.12 + 0.88 * exp(0.8 * min(front, 0.0));
            vec4 film = vec4(vec3(0.03, 0.04, 0.05) * light, 1.0) * 0.30 * wet;
            film = mix(film, vec4(water.rgb * light, 1.0), 0.28 * runs * wet);
            film = mix(film, vec4(mix(FogColor.rgb, vec3(0.82, 0.90, 0.98) * light, 0.4), 1.0), min(sheen, 0.85));
            lit = film.rgb / max(film.a, 1e-3);
            alpha = film.a;
        }
        float foam = surf.r * TextureMat[1].w;
        if (foam > 0.01) {
            float c = sand ? sand_foam(across, foam) * wet : foam_at(world - drift, across, foam, fresh, drawn);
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
            if (sand) {
                // (a hand's breadth of froth along that line while it runs up, a thread when it comes to rest)
                vec2 q = floor(across * 16.0) / 16.0;
                float u = q.x + 23.0 * drift.y, inside = step(0.0, front);
                float broad = max((0.03 + 0.34 * noise(vec2(1.3 * u, 2.0)) * noise(vec2(0.37 * u, 4.0))) * (0.3 + 1.2 * fresh), 0.045);
                float bits = 0.6 * noise(q * 5.0 + 17.0) + 0.4 * hash(floor(across * 16.0) + 31.0);
                c = max(c * mix(0.3 * (1.0 - smoothstep(0.15, 0.4, foam)), 1.0, inside), inside * step(front + 0.10 * (bits - 0.5), broad) * smoothstep(0.08, 0.45, foam) * (0.72 + 0.28 * bits));
            }
            lit = mix(lit, light * (0.74 + 0.24 * grain) * (0.84 + 0.16 * n.y), c);
            // (old foam is a thin veil)
            alpha = mix(alpha, 1.0, c * (sand ? 1.0 : mix(0.75, 1.0, max(fresh, roll))));
        }
        color = vec4(lit, alpha);
    }
    fragColor = apply_fog(color * ColorModulator, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd,
            FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
