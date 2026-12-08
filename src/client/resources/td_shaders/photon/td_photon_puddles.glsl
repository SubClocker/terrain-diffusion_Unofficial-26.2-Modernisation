/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Wet ground and puddles that dry after the rain. Photon's puddles follow Iris' wetness, which
    follows the rain level; under the regional weather they follow the water the mod keeps on the
    ground around the player instead (uGroundWater): rain wets surfaces within a few game minutes
    and fills the hollows; afterwards sun, wind and dry air dry them, wet surfaces first, the
    puddles later, shrinking into the deepest hollows. Without the regional weather Photon's own
    puddles are drawn.
    Dew (uDew, declared in td_weather.glsl): after a clear, calm night grass, leaves and the open
    ground glisten at dawn, small droplets catching the low sun, and the sheen dries as the sun
    rises (or, below freezing, a whitish hoar frost). It needs Photon's rain puddles on (the
    default), whose pass this is.
*/

uniform vec2 uGroundWater;   // x how wet surfaces are 0..1, y how full the puddles are 0..1

bool get_rain_puddles(
    vec3 world_pos,
    vec3 flat_normal,
    vec2 light_levels,
    float porosity,
    uint material_mask,
    inout vec3 normal,
    inout vec3 albedo,
    inout vec3 f0,
    inout float roughness,
    inout float ssr_multiplier
) {
    if (uWeatherActive < 0.5) {
        return td_photon_get_rain_puddles(
            world_pos, flat_normal, light_levels, porosity, material_mask,
            normal, albedo, f0, roughness, ssr_multiplier
        );
    }

#ifndef RAIN_PUDDLES
    return false;
#endif

    // dew (and hoar frost) at dawn on what faces the open sky: grass, leaves, the ground; it dries as the sun rises
    float dew = clamp01(uDew.x) * linear_step(13.0 / 15.0, 1.0, light_levels.y) * (1.0 - cube(light_levels.x));
    bool plant = material_mask >= MATERIAL_SMALL_PLANTS && material_mask <= MATERIAL_LEAVES;
    dew *= plant ? 1.0 : 0.7 * clamp01(flat_normal.y);
    bool dewy = dew > eps;
    if (dewy) {
        // the droplets: a fine glint here and there, a soft sheen between
        float glint = step(0.8, texture(noisetex, world_pos.xz * 1.7 + world_pos.y * 0.37).x);
        float frost = clamp01(uDew.y);
        roughness = mix(roughness, min(roughness, mix(0.42, 0.06, glint)), dew * (1.0 - frost));
        f0 = max(f0, vec3(0.02 * dew));
        albedo = mix(albedo, vec3(0.8, 0.85, 0.9), 0.45 * dew * frost);   // hoar frost whitens
        roughness = mix(roughness, 0.7, dew * frost);
    }

    if (material_mask == MATERIAL_LEAVES) {
        return dewy;
    }

    // only where the rain reaches: open to the sky, away from torches (Photon's own test)
    float exposed = biome_may_rain * (1.0 - cube(light_levels.x))
        * linear_step(14.0 / 15.0, 1.0, light_levels.y);
    float wet = clamp01(uGroundWater.x) * exposed;
    float fill = clamp01(uGroundWater.y);
    if (wet < eps && fill < eps) {
        return dewy;
    }

    // the ground's relief in Photon's puddle noise: high where the hollows are
    float relief = texture(noisetex, world_pos.xz * 0.025).w;

    // puddles shrink into the deepest hollows as they dry
    float level = mix(0.62, 0.45, sqrt(fill));

    // damp surfaces dry first on the high spots; a damp rim stays round the puddles
    float damp = clamp01((wet - 0.5 * (1.0 - relief)) / 0.3);
    damp = max(damp, linear_step(level - 0.12, level, relief) * min(1.0, 3.0 * fill) * exposed);
    albedo *= 1.0 - 0.45 * porosity * damp;                                // soaked soil and sand darken
    roughness = mix(roughness, roughness * 0.35, damp * (1.0 - porosity)); // wet stone shines
    float puddle = fill > eps ? linear_step(level, level + 0.04, relief) : 0.0;
    puddle *= step(0.99, flat_normal.y) * exposed;

    if (puddle < eps) {
        return damp > eps || dewy;
    }

    const float puddle_f0 = 0.02;
    const float puddle_roughness = 0.002;

    albedo *= 1.0 - 0.67 * porosity * puddle;
    puddle *= 1.0 - porosity;
    albedo *= 1.0 - 0.33 * puddle;

    f0 = max(f0, mix(f0, vec3(puddle_f0), puddle));
    roughness = mix(roughness, puddle_roughness, puddle);   // a mirror only where the water is
    ssr_multiplier = max(ssr_multiplier, puddle);

    // ripples while it rains
    const float h = 0.1;
    float ripple0 = get_ripple_height(world_pos.xz);
    float ripple1 = get_ripple_height(world_pos.xz + vec2(h, 0.0));
    float ripple2 = get_ripple_height(world_pos.xz + vec2(0.0, h));

    vec3 ripple_normal = vec3(ripple1 - ripple0, ripple2 - ripple0, h);
    ripple_normal.xy *= 0.05
        * smoothstep(0.0, 0.1, abs(dot(flat_normal, normalize(world_pos - cameraPosition))));
    ripple_normal = normalize(ripple_normal).xzy;

    normal = mix(normal, flat_normal, puddle);
    normal = mix(normal, ripple_normal, puddle * rainStrength);
    normal = normalize_safe(normal);

    return true;
}
