/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    The regional weather's clouds, raymarched out to the edge of the drawn world (Distant
    Horizons included). While the weather is on and the player lets it (the default), they
    replace Photon's own cloud layers: every cloud type from the weather (cumulus to
    cumulonimbus, stratocumulus, stratus and nimbostratus, altocumulus and altostratus, cirrus
    and cirrostratus, wave clouds) with their rain shafts. Otherwise Photon draws its own clouds
    and only the storm cells, their anvils, shelf clouds and rain shafts are added, blended like
    one more layer.
*/

CloudsResult draw_clouds(
    vec3 air_viewer_pos,
    vec3 ray_dir,
    vec3 clear_sky,
    float distance_to_terrain,
    float dither
) {
    bool all = td_replaces_clouds();
    CloudsResult packs = clouds_not_hit;
    float under = 1.0;
#if defined PROGRAM_DEFERRED0
    // (the map of the sky goes on below the horizon as the air down there, lit by the sun. Under a closed sky none gets
    // there: the haze far land fades into has the deck's colour, and was a blue strip between it and the sea)
    if (all && ray_dir.y < 0.0) {
        under = uSkyClosed;
        if (under < 0.01) return packs;
        ray_dir = normalize(vec3(ray_dir.x, 0.015, ray_dir.z));
    }
#endif
    // (just taken to another place, its weather a moment away: a plain sky, not the pack's clouds for that moment)
    if (!all && td_awaits_weather()) {
        return packs;
    }
    if (!all) {
        packs = td_photon_draw_clouds(
            air_viewer_pos,
            ray_dir,
            clear_sky,
            distance_to_terrain,
            dither
        );
        if (!td_active()) {
            return packs;
        }
    }
    // (td_render_clouds is called once, for both ways: to a compiler every call is a whole copy of it)
    float deep_only = all ? 0.0 : 1.0;

    // Photon's cloud space (metres, CLOUDS_SCALE per block, from the planet's centre) to world blocks
    float altitude = (length(air_viewer_pos) - planet_radius) / CLOUDS_SCALE;
    // (td_world_pos: the true world position, not Iris' shifted cameraPosition)
    vec3 origin = td_world_pos(vec3(air_viewer_pos.x, 0.0, air_viewer_pos.z) / CLOUDS_SCALE);
    origin.y = SEA_LEVEL + altitude;
    float max_distance
        = distance_to_terrain >= 0.0 ? distance_to_terrain / CLOUDS_SCALE : -1.0;

    // light, as Photon lights its cumulus
    bool moonlit = sun_dir.y < -0.04;
    vec3 light_dir = moonlit ? moon_dir : sun_dir;
    vec3 base_pos = vec3(
        0.0,
        planet_radius + max(uCloudBaseAltitudeY - SEA_LEVEL, 0.0) * CLOUDS_SCALE,
        0.0
    );
    vec3 light_color
        = sunlight_color * atmosphere_transmittance(base_pos, light_dir);
    light_color = atmosphere_post_processing(light_color);
    light_color *= moonlit ? moon_color : sun_color;
    // the same at the middle and the high cloud, through the thinner air above the low cloud
    td_sun_at_height = true;
    td_sun_mid = atmosphere_post_processing(sunlight_color
            * atmosphere_transmittance(vec3(0.0, planet_radius + td_mid_base_m() + 500.0, 0.0), light_dir))
        * (moonlit ? moon_color : sun_color);
    td_sun_high = atmosphere_post_processing(sunlight_color
            * atmosphere_transmittance(vec3(0.0, planet_radius + td_high_m(), 0.0), light_dir))
        * (moonlit ? moon_color : sun_color);
    float high_sun = moonlit ? 0.0 : smoothstep(0.12, 0.5, sun_dir.y);
    {
        // cloud under a high sun is white to the eye and to a camera, which take daylight, the sun's and the sky's
        // together, for white; Photon's noon sun alone drew it cream (223, 217, 208 on the screen). Towards a low
        // sun the colour is all the sun's
        float w = 0.8 * high_sun;
        light_color = mix(light_color, vec3(max_of(light_color)), w);
        td_sun_mid = mix(td_sun_mid, vec3(max_of(td_sun_mid)), w);
        td_sun_high = mix(td_sun_high, vec3(max_of(td_sun_high)), w);
    }

    // the player's quality (the sky map Photon lights the world with is small and blurred: few steps)
#if defined PROGRAM_DEFERRED0
    int steps = 16;
    int light_steps = 2;
    float detail = 0.0;
#else
    int steps = clamp(int(uCloudQuality.x), 24, 128);
    int light_steps = clamp(int(uCloudQuality.y), 2, 8);
    float detail = clamp(uCloudQuality.z, 0.0, 1.0);
#endif

    // the haze the far cloud fades into: the light the air scatters towards the viewer along this
    // very ray (Photon's clear sky there, as its own aerial perspective uses), not the sky's colour
    // high up to one side (sky_color), which at a low sun is several times darker than the
    // horizon and gave a dark band of far cloud at sunrise; in rain, the grey weather sky
    vec3 haze = mix(clear_sky, sky_color * rcp(tau), rainStrength) * 12.5663706;

    // (Photon's aerial perspective is laid over the clouds below)
    td_haze_share = 0.35;
    TdClouds c = td_render_clouds(
        origin,
        ray_dir,
        max_distance,
        light_dir,
        light_color,
        sky_color,
        haze,
        deep_only,
        dither,
        steps,
        light_steps,
        detail,
        false
    );
    // noctilucent and nacreous clouds in the twilight, high above everything (open sky only), lit by
    // the sun above the atmosphere from below the horizon
    if (distance_to_terrain < 0.0) {
        c.scattering += c.transmittance * td_middle_atmosphere(ray_dir, sun_dir, sunlight_color * sun_color);
    }
    // (nothing hit: no cloud, no rain and no distant flash's glow)
    if (c.transmittance > 0.999 && dot(c.scattering, vec3(1.0)) < 1e-6) {
        return all ? clouds_not_hit : blend_layers(packs, clouds_not_hit);
    }

    float apparent_distance = c.depth * CLOUDS_SCALE;
    // (Photon's air scatters blue about 1.6 times as strongly as real air does at its blue primary, 467 nm (4.1e-5 against
    // 2.5e-5 per metre): nothing to see near by, but a storm 70 km off drowned in it. Two thirds of the way
    // counts)
    vec3 scattering = clouds_aerial_perspective(
        c.scattering,
        c.transmittance,
        air_viewer_pos,
        air_viewer_pos + ray_dir * (0.65 * td_air_metres(apparent_distance)),
        ray_dir,
        // (the light scattered in towards the viewer over a few tens of kilometres near the ground is paler than the sky
        // high up: haze is white; without it a storm's shaded side was sky blue)
        mix(clear_sky, vec3(dot(clear_sky, luminance_weights_rec2020)), 0.55 * high_sun)
    );

    CloudsResult ours = CloudsResult(
        vec4(scattering, c.ambient),
        c.transmittance,
        // (what the frames before are carried along by: td_photon_upscaling.glsl)
        td_nearness > 0.0 ? CLOUDS_SCALE / td_nearness : apparent_distance
    );
    ours.scattering *= under;
    ours.transmittance = mix(1.0, ours.transmittance, under);
    return all ? ours : blend_layers(packs, ours);
}
