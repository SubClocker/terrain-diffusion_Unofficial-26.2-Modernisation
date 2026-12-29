package com.github.xandergos.terraindiffusionmc.client.shader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Puts the regional weather into shader packs, on this computer only:
 * <ul>
 *   <li>writes the mod's own pack, "Terrain Diffusion Weather (standalone).zip", into the
 *       shaderpacks folder: clouds, storms and rain shafts to the horizon, swaying plants, cloud
 *       shadows, with vanilla-like lighting;</li>
 *   <li>for every Photon pack in that folder (zip or folder), writes a patched copy next to it,
 *       "&lt;name&gt; + TD Weather.zip", that draws the regional weather. The original is not
 *       touched, and no part of Photon is shipped with the mod: the patch adds the mod's own
 *       include files and a few lines that call them, on the user's own copy.</li>
 * </ul>
 * A copy is rewritten when the original changes, or the mod's shaders or patch do. Pure Java (no game classes), so it
 * also runs from the command line: {@code java -cp terrain-diffusion-mc.jar
 * com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackInstaller <shaderpacks folder>
 * [metres per block] [sea level]}.
 */
public final class ShaderPackInstaller {
    /**
     * Bumped when the way copies are written changes. A change to the bundled shaders or to the
     * patch's edits needs no bump: the marker also holds a fingerprint of them ({@link #stamp()}).
     */
    static final String VERSION = "13";
    static final String STANDALONE_NAME = "Terrain Diffusion Weather (standalone).zip";
    static final String SUFFIX = " + TD Weather.zip";
    private static final String MARKER = "shaders/td_weather_patch.txt";
    private static final String RESOURCES = "/td_shaders/";

    /**
     * What the marker says of a pack that draws the ground sunken on the round Earth (World Curvature): a patched Photon,
     * all of it; the standalone pack, only what its own programs draw (entities and particles are drawn by Iris').
     */
    private static final String CURVE = "far ground sinks on the round Earth", CURVE_REAL = CURVE + " (the real curve only)";
    /** The mod's own distant view, by the name it has in the list of patches. */
    static final String FAR = "the mod's own distant land";

    /** How much of World Curvature a pack can draw. */
    public enum Curve { NONE, REAL_ONLY, FULL }

    /** The files bundled with the mod: shared include, Photon glue, standalone pack. */
    private static final String[] INCLUDE = {"include/td/td_weather.glsl"};
    private static final String[] PHOTON_GLUE = {
            "photon/td_photon_coverage.glsl", "photon/td_photon_storms.glsl", "photon/td_photon_shadow.glsl",
            "photon/td_photon_puddles.glsl", "photon/td_photon_sky.glsl", "photon/td_photon_upscaling.glsl",
            "photon/td_photon_grade.glsl", "photon/td_photon_fog.glsl", "photon/td_photon_waves.glsl",
            "photon/td_photon_water_normal.glsl", "photon/td_photon_heave.glsl", "photon/td_photon_surf.glsl",
            "photon/td_photon_river.glsl", "photon/td_photon_lee.glsl", "photon/td_photon_wake.glsl", "photon/td_photon_fall.glsl",
            "photon/td_photon_surf_vertex.glsl", "photon/td_photon_water_colour.glsl", "photon/td_photon_caustics.glsl",
            "photon/td_photon_far.glsl", "photon/td_photon_far_haze.glsl", "photon/td_photon_far_air.glsl", "photon/td_photon_far_vertex.glsl", "photon/td_photon_far_fragment.glsl"};

    /** What happened to one pack. */
    public record Result(String pack, String output, String status, List<String> skipped) {
    }

    private ShaderPackInstaller() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 1) {
            System.out.println("usage: ShaderPackInstaller <shaderpacks folder> [metres per block] [sea level]");
            return;
        }
        float mpb = args.length > 1 ? Float.parseFloat(args[1]) : 5f;
        int sea = args.length > 2 ? Integer.parseInt(args[2]) : 63;
        for (Result r : installAll(Path.of(args[0]), mpb, sea, System.out::println)) {
            System.out.println(r.pack() + ": " + r.status() + (r.output() == null ? "" : " -> " + r.output())
                    + (r.skipped().isEmpty() ? "" : " (not patched: " + String.join(", ", r.skipped()) + ")"));
        }
    }

    /**
     * Installs the standalone pack and patches every Photon pack in {@code shaderpacks}.
     *
     * @param metresPerBlock world scale, for Photon's cloud scale (its option keeps working)
     * @param seaLevel       sea level of the world, for Photon's sea level option
     */
    public static List<Result> installAll(Path shaderpacks, float metresPerBlock, int seaLevel, Consumer<String> log)
            throws IOException {
        Files.createDirectories(shaderpacks);
        List<Result> results = new ArrayList<>();
        results.add(installStandalone(shaderpacks));
        List<Path> packs;
        try (Stream<Path> s = Files.list(shaderpacks)) {
            packs = s.filter(ShaderPackInstaller::mayBePhoton).sorted().toList();
        }
        for (Path pack : packs) {
            try {
                Result r = patchPhoton(pack, metresPerBlock, seaLevel);
                if (r != null) results.add(r);
            } catch (IOException | RuntimeException e) {
                log.accept("Could not patch " + pack.getFileName() + ": " + e);
                results.add(new Result(pack.getFileName().toString(), null, "failed: " + e.getMessage(), List.of()));
            }
        }
        return results;
    }

    private static boolean mayBePhoton(Path p) {
        String name = p.getFileName().toString();
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.contains("photon") || name.endsWith(SUFFIX)) return false;
        return Files.isDirectory(p) || lower.endsWith(".zip");
    }

    // --- the standalone pack --------------------------------------------------------------------

    static Result installStandalone(Path shaderpacks) throws IOException {
        Path out = shaderpacks.resolve(STANDALONE_NAME);
        if (upToDate(out, null)) return new Result(STANDALONE_NAME, STANDALONE_NAME, "up to date", List.of());
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String f : list("standalone/files.txt")) files.put(f, resource("standalone/" + f));
        files.put("shaders/include/td/td_weather.glsl", resource(INCLUDE[0]));
        files.put(MARKER, marker("standalone", List.of(CURVE_REAL), List.of()));
        writeZip(out, files);
        return new Result(STANDALONE_NAME, STANDALONE_NAME, "installed", List.of());
    }

    // --- Photon -----------------------------------------------------------------------------------

    /**
     * One change to Photon: every edit must find its anchor (once), or none is made. An edit
     * whose replacement is null is a guard instead: the patch is made only if the anchor is
     * nowhere in the file (a declaration the patch adds itself, which Photon must not have).
     */
    /** The file of an {@link Edit#absent} guard that checks every shader source of the pack. */
    private static final String ANY_FILE = "*";

    private record Edit(String file, String anchor, String replacement) {
        static Edit absent(String file, String text) {
            return new Edit(file, text, null);
        }

        /** Requires the anchor once and leaves it as it is. */
        static Edit present(String file, String text) {
            return new Edit(file, text, text);
        }
    }

    private record Patch(String name, List<Edit> edits) {
    }

    private static List<Patch> photonPatches(float metresPerBlock, int seaLevel) {
        String tag = "// Terrain Diffusion: regional weather (added by the mod's patcher)\n";
        List<Patch> patches = new ArrayList<>();
        patches.add(new Patch("weather uniforms and functions", List.of(new Edit("shaders/include/global.glsl",
                "#include \"/settings.glsl\"\n",
                "#include \"/settings.glsl\"\n\n" + tag
                        // (only three programs draw the clouds or their shadow; the others compile many times faster without them)
                        + "#define TD_NO_MARCH\n"
                        + "#if !defined fsh || !(defined PROGRAM_DEFERRED0 || defined PROGRAM_DEFERRED1)\n#define TD_NO_CLOUD_DRAWING\n#endif\n"
                        + "#if !defined fsh || !defined PROGRAM_PREPARE\n#define TD_NO_CLOUD_SHADOW\n#endif\n"
                        + "#if defined PROGRAM_DEFERRED0\n#define TD_SMALL_MAP\n#endif\n"
                        + "#include \"/include/td/td_weather.glsl\"\n"))));
        patches.add(new Patch("cloud coverage", List.of(
                new Edit("shaders/include/sky/clouds/coverage_map.glsl",
                        "float clouds_cumulus_local_coverage(vec2 pos) {\n",
                        "float td_photon_local_coverage(vec2 pos) {\n"),
                new Edit("shaders/include/sky/clouds/coverage_map.glsl",
                        "vec2 project_clouds_cumulus_coverage_map(vec3 pos) {\n",
                        tag + "#include \"/include/td/td_photon_coverage.glsl\"\n\n"
                                + "vec2 project_clouds_cumulus_coverage_map(vec3 pos) {\n"))));
        patches.add(new Patch("the weather's clouds (all of them, or the storms over Photon's own)", List.of(
                new Edit("shaders/include/sky/clouds.glsl", "CloudsResult draw_clouds(\n",
                        "CloudsResult td_photon_draw_clouds(\n"),
                new Edit("shaders/include/sky/clouds.glsl", "#endif // INCLUDE_SKY_CLOUDS\n",
                        tag + "#include \"/include/td/td_photon_storms.glsl\"\n\n#endif // INCLUDE_SKY_CLOUDS\n"))));
        patches.add(new Patch("cloud shadows", List.of(
                new Edit("shaders/include/lighting/cloud_shadows.glsl", "vec2 render_cloud_shadow_map(vec2 uv) {\n",
                        tag + "#include \"/include/td/td_photon_shadow.glsl\"\n\nvec2 render_cloud_shadow_map(vec2 uv) {\n"),
                new Edit("shaders/include/lighting/cloud_shadows.glsl", "    return vec2(shadow, shadow_cumulus_only);\n",
                        "    td_photon_shadow(shadow, shadow_cumulus_only, ray_origin); " + tag
                                + "    return vec2(shadow, shadow_cumulus_only);\n"))));
        // Photon's map of cloud shadows fades out on ground above its own cloud layer (1.2 to 2.4 km
        // above sea level), so it also faded on high plateaus under the weather's clouds, which start
        // at their own base. While the weather draws the clouds, ground fades out of the map over
        // the first 1.2 km above that base.
        patches.add(new Patch("cloud shadows up to the weather's cloud base", List.of(
                new Edit("shaders/include/lighting/cloud_shadows.glsl",
                        "    float altitude_fraction\n        = linear_step(clouds_cumulus_radius, clouds_cumulus_top_radius, r);\n",
                        "    float altitude_fraction\n        = linear_step(clouds_cumulus_radius, clouds_cumulus_top_radius, r);\n"
                                + "    " + tag
                                + "    if (td_replaces_clouds()) {\n"
                                + "        altitude_fraction = linear_step(uCloudBaseAltitudeY,\n"
                                + "            uCloudBaseAltitudeY + 1200.0 / td_mpb(), scene_pos.y + eyeAltitude);\n"
                                + "    }\n"))));
        // Photon draws its clouds a quarter of the resolution at a time, each 4x4 block for the
        // farthest depth in it, and carries the frames before along with its own cloud wind. The
        // weather's low clouds and rain lie in front of terrain: the sky's clouds were laid over
        // trees and cacti and dragged across them, piling up while the player stood still (a grey,
        // dithered veil). Under the weather each pixel is drawn for its own depth, and the
        // upscaling keeps the sky with the weather's drift and terrain with only what lies in
        // front of it (td_photon_upscaling.glsl).
        patches.add(new Patch("the weather's clouds and rain in front of terrain, without a veil", List.of(
                new Edit("shaders/program/d1_clouds.fsh",
                        "    // Get maximum depth from area covered by this fragment\n"
                                + "    float depth_max = depth_max_4x4(depthtex1, taau_render_scale);\n",
                        "    // Get maximum depth from area covered by this fragment\n"
                                + "    " + tag
                                + "    // (under the weather: the depth of the pixel drawn this frame)\n"
                                + "    float depth_max = td_weather_sky()\n"
                                + "        ? texelFetch(depthtex1, min(checkerboard_pos, ivec2(view_res) - 1), 0).x\n"
                                + "        : depth_max_4x4(depthtex1, taau_render_scale);\n"
                                + "    // (how wide a pixel sees: the clouds are drawn no finer)\n"
                                + "    td_px_rad = 2.0 * gbufferProjectionInverse[1][1] * view_pixel_size.y / float(taau_render_scale);\n"),
                new Edit("shaders/program/d1_clouds.fsh",
                        "    float depth_lod\n        = depth_max_4x4(lod_depth_tex_shading, lod_depth_tex_scale);\n",
                        "    float depth_lod = td_weather_sky() " + "/* " + "Terrain Diffusion */\n"
                                + "        ? texelFetch(lod_depth_tex_shading, min(checkerboard_pos, ivec2(view_res) - 1), 0).x\n"
                                + "        : depth_max_4x4(lod_depth_tex_shading, lod_depth_tex_scale);\n"),
                new Edit("shaders/program/d1_clouds.fsh",
                        "    clouds.xyz += draw_aurora(ray_dir, dither) * clouds.w;\n",
                        "    " + tag
                                + "    // (not on terrain: the weather lays this pixel over terrain whatever it holds)\n"
                                + "    if (!td_weather_sky() || distance_to_terrain < 0.0)\n"
                                + "    clouds.xyz += draw_aurora(ray_dir, dither) * clouds.w;\n"),
                new Edit("shaders/program/d2_clouds_upscaling.fsh",
                        "#include \"/include/utility/space_conversion.glsl\"\n",
                        "#include \"/include/utility/space_conversion.glsl\"\n\n" + tag
                                + "#include \"/include/td/td_photon_upscaling.glsl\"\n"),
                new Edit("shaders/program/d2_clouds_upscaling.fsh",
                        "#if !defined WORLD_OVERWORLD\n    return;\n#endif\n",
                        "#if !defined WORLD_OVERWORLD\n    return;\n#endif\n\n    " + tag
                                + "    if (td_weather_sky()) {\n"
                                + "        vec4 td_history;\n"
                                + "        vec3 td_data;\n"
                                + "        td_upscale_clouds(uv, dst_texel, src_texel, is_hand, td_history, td_data);\n"
                                + "        clouds_history = td_history;\n"
                                + "        clouds_data = td_data;\n"
                                + "        return;\n"
                                + "    }\n"),
                // (Photon's own clouds after a jump: at the picture's edge its box also takes what lies outside, which is
                // empty sky, and the old place's sky stayed there as a frame)
                new Edit("shaders/program/d2_clouds_upscaling.fsh",
                        "    disocclusion = disocclusion || world_age_changed;\n",
                        "    disocclusion = disocclusion || world_age_changed || td_new_sky(); " + tag))));
        // The sun's disc is about 260 times as bright as the sky around it, and the weather's clouds
        // leave up to 1 % of it (they stop marching there): a crisp sun showed through any deck.
        // Behind them, the discs of the sun and moon fade as behind Photon's own clouds.
        patches.add(new Patch("the sun and moon behind the weather's clouds", List.of(
                new Edit("shaders/include/sky/sky.glsl", "const float sun_luminance = rcp(\n",
                        tag + "#include \"/include/td/td_photon_sky.glsl\"\n\nconst float sun_luminance = rcp(\n"),
                new Edit("shaders/include/sky/sky.glsl", "    // Shader sun\n    sky += draw_sun(ray_dir);\n",
                        "    // Shader sun\n    sky += draw_sun(ray_dir) * td_photon_disc_visibility(clouds_and_aurora.a); " + tag),
                new Edit("shaders/include/sky/sky.glsl", "    sky += moon.rgb;\n",
                        "    sky += moon.rgb * td_photon_disc_visibility(clouds_and_aurora.a); " + tag))));
        // Photon's light shafts fill the air from the ground to the middle of its own cloud layer
        // (1.2 to 2.4 km), with the cloud shadow map, and its sky takes them as lying in front of
        // every cloud. The weather's clouds start lower (300 m above the ground in humid air), so
        // the shafts' haze lay over them and their shadows showed as flat dark copies of them on a
        // bright sky, while the clouds faded out behind. Their amount came from Photon's own
        // coverage, which with the weather's humidity is high in any humid climate however clear
        // the sky. While the weather draws the clouds: the shafts stop at its cloud base, and come
        // with its cover over the player (Photon's thresholds). In the moment between a jump and the new place's
        // weather there are none: Photon's own amount made the plain sky a white one there, a flash.
        patches.add(new Patch("light shafts below the weather's clouds", List.of(
                new Edit("shaders/include/sky/crepuscular_rays.glsl",
                        "    const float volume_outer_radius\n        = clouds_cumulus_radius + clouds_cumulus_thickness * 0.5;\n",
                        "    float volume_outer_radius\n        = clouds_cumulus_radius + clouds_cumulus_thickness * 0.5;\n"
                                + "    " + tag
                                + "    if (td_replaces_clouds()) {\n"
                                + "        volume_outer_radius = max(planet_radius + max(uCloudBaseAltitudeY - SEA_LEVEL, 0.0) * CLOUDS_SCALE,\n"
                                + "                                  volume_inner_radius + 1.0);\n"
                                + "    }\n"),
                // (Photon reckons the eye's height from y = 0 here, everywhere else from the sea: with the sea at -656 the shafts went on far over the clouds' base)
                new Edit("shaders/include/sky/crepuscular_rays.glsl", "float r = planet_radius + eyeAltitude * CLOUDS_SCALE;", "float r = planet_radius + (eyeAltitude - SEA_LEVEL) * CLOUDS_SCALE;"),
                new Edit("shaders/include/weather/clouds.glsl", "\n    return params;\n}\n",
                        "\n    " + tag
                                + "    if (td_replaces_clouds()) {\n"
                                + "        params.crepuscular_rays_amount = dampen(clamp01(2.0 * weather.humidity))\n"
                                + "            * linear_step(0.45, 0.7, uWeatherHere.x);\n"
                                + "    } else if (td_awaits_weather()) {\n"
                                + "        params.crepuscular_rays_amount = 0.0;\n"
                                + "    }\n"
                                + "\n    return params;\n}\n"))));
        // Photon's puddles follow Iris' wetness, which follows the rain level and dries in a fixed
        // way (and its puddles turn to mirrors at any wetness at all). Under the regional weather
        // they follow the water the mod keeps on the ground (uGroundWater), which dries with the
        // sun, the wind and the air; the gate before them in the deferred pass asks the same.
        patches.add(new Patch("wet ground and puddles that dry after the rain", List.of(
                new Edit("shaders/include/surface/rain_puddles.glsl", "bool get_rain_puddles(\n",
                        "bool td_photon_get_rain_puddles(\n"),
                new Edit("shaders/include/surface/rain_puddles.glsl", "#endif // INCLUDE_MISC_RAIN_PUDDLES\n",
                        tag + "#include \"/include/td/td_photon_puddles.glsl\"\n\n#endif // INCLUDE_MISC_RAIN_PUDDLES\n"),
                new Edit("shaders/program/d4_deferred_shading.fsh",
                        "        if (wetness > eps && biome_may_rain > eps) {\n",
                        "        if ((uWeatherActive > 0.5 ? max(max(uGroundWater.x, uGroundWater.y), uDew.x) : wetness) > eps\n"
                                + "            && (biome_may_rain > eps || uDew.x > eps)) { " + tag))));
        // the land's light: darker under storms, lit by the flashes around (td_flash_ambient, 0 without any)
        patches.add(new Patch("darker sky light under storms, lightning lighting the land", List.of(new Edit("shaders/program/d0_sky_map.vsh",
                "    ambient_color = get_ambient_color();\n",
                "    ambient_color = get_ambient_color();\n    ambient_color *= td_ambient_dim_here(); "
                        + "ambient_color += td_flash_ambient(); " + tag))));
        // Photon's own flash (the whole sky brightening while a bolt entity exists) would double the weather's flashes,
        // which light the clouds where they are: it is off while the weather draws the clouds (with Photon's own
        // clouds kept, Photon's flash stays, since the weather's light reaches only its deep storm cells). Guarded: should the define not be there,
        // the patch is skipped and only the doubled flash remains.
        String flash = "shaders/include/misc/lightning_flash.glsl";
        patches.add(new Patch("Photon's own lightning flash off under the weather", List.of(
                Edit.present(flash, "uniform float lightning_flash_iris;\n"),
                new Edit(flash, "#define LIGHTNING_FLASH_UNIFORM lightning_flash_iris\n",
                        "#if defined TD_WEATHER /* " + "Terrain Diffusion: the weather's flashes light the clouds instead */\n"
                                + "#define LIGHTNING_FLASH_UNIFORM (td_replaces_clouds() ? 0.0 : lightning_flash_iris)\n"
                                + "#else\n#define LIGHTNING_FLASH_UNIFORM lightning_flash_iris\n#endif\n"))));
        patches.add(new Patch("temperature, humidity and wind", List.of(new Edit("shaders/include/weather/core.glsl",
                "    weather.wind = weather_wind();\n",
                "    weather.wind = weather_wind();\n\n    " + tag
                        + "    if (uWeatherActive > 0.5) {\n"
                        + "        weather.temperature = clamp((uWeatherHere.z + 5.0) / 40.0, 0.0, 1.0);\n"
                        + "        weather.humidity = clamp(uWeatherHere.w, 0.0, 1.0);\n"
                        + "        weather.wind = clamp(length(uWindVector) / 14.0, 0.0, 1.0);\n"
                        + "    }\n"))));
        // The colour follows the air temperature over the player (cold: bluer, paler, cooler shadows;
        // hot: warmer, bleached highlights), before Photon's own grading and tone mapping, and hot
        // ground shimmers far off in the midday sun (td_photon_grade.glsl). Nothing changes in mild
        // air, with the setting at 0, indoors, or without the weather.
        // The glue declares depthtex0, far, time_midnight and the two inverse matrices itself and uses
        // Photon's uv, time_noon and hand_depth: a Photon that declares the former in this pass or
        // lacks the latter gets no grade, rather than a pass that does not compile.
        String c19 = "shaders/program/c19_color_grading.fsh";
        patches.add(new Patch("colour that follows the temperature, heat shimmer", List.of(
                Edit.absent(c19, "depthtex0"),
                Edit.absent(c19, "uniform float far;"),
                Edit.absent(c19, "gbufferProjectionInverse"),
                Edit.absent(c19, "gbufferModelViewInverse"),
                Edit.present(c19, "in vec2 uv;\n"),
                Edit.present(c19, "uniform float time_noon;\n"),
                Edit.absent(c19, "time_midnight"),
                Edit.present("shaders/include/global.glsl", "const float hand_depth = "),
                new Edit("shaders/program/c19_color_grading.fsh", "uniform vec2 view_pixel_size;\n",
                        "uniform vec2 view_pixel_size;\n\n" + tag + "#include \"/include/td/td_photon_grade.glsl\"\n"),
                new Edit("shaders/program/c19_color_grading.fsh", "    scene_color = texelFetch(colortex5, texel, 0).rgb;\n",
                        "    scene_color = td_photon_scene(texel); " + tag),
                new Edit("shaders/program/c19_color_grading.fsh", "    scene_color = grade_input(scene_color);\n",
                        "    scene_color = td_temperature_grade(scene_color, td_photon_lum_weights, 1.0 - time_midnight); " + tag
                                + "    scene_color = grade_input(scene_color);\n"))));
        // clearer air in deep cold, hazier in heat (the aerosol, Mie, part of Photon's fog). Under the weather Photon's
        // own fog of falling rain and snow (a fixed density whatever falls) is off: the weather's mist replaces it
        // (td_photon_fog.glsl, by the rain rate, the snow and the wind); without the weather, as before.
        String fog = "shaders/include/weather/fog.glsl";
        patches.add(new Patch("haze that follows the temperature, the weather's rain mist instead of Photon's", List.of(
                Edit.present(fog, "rainStrength * biome_may_snow"),
                new Edit(fog, "    // Weather influence\n    mie = mix(\n",
                        "    float td_clear_mie = mie + 8.0 * AIR_FOG_MIE_DENSITY_NOON * sqr(clamp01(weather.humidity * rcp(0.8))); " + tag
                                + "    // Weather influence\n    mie = mix(\n"),
                new Edit(fog,
                "    float mie_albedo = mix(0.9, 0.5, rainStrength * biome_may_rain);\n",
                "    " + tag
                        + "    if (uWeatherActive > 0.5) mie = td_clear_mie * td_haze_scale();\n"
                        + "    else mie *= mix(td_haze_scale(), 1.0, clamp01(rainStrength * (biome_may_rain + biome_may_snow)));\n"
                        + "    float mie_albedo = uWeatherActive > 0.5 ? 0.9 : mix(0.9, 0.5, rainStrength * biome_may_rain);\n"))));
        // The weather's mist of rain and snow and the fog lying on the ground (td_fog_sigma) in Photon's air fog, both
        // the raymarched (light shafts) and the analytic one (the sky map, behind translucents, without VL). The fog's
        // volume reaches up to the weather's cloud base, where the rain falls from. Both are outdoor air, left out
        // where the eye and what is seen have little skylight (caves, rooms). Guarded: the volume top is only
        // made a function where Photon uses it as a plain value in the two places known.
        String rm = "shaders/include/fog/overworld/raymarched.glsl", an = "shaders/include/fog/overworld/analytic.glsl";
        String fogInclude = tag + "#include \"/include/td/td_photon_fog.glsl\"\n";
        patches.add(new Patch("the weather's rain mist and ground fog", List.of(
                Edit.present(rm, "        = (air_fog_volume_top - eyeAltitude) / world_dir.y;\n"),
                Edit.present(rm, "    } else if (eyeAltitude < air_fog_volume_top) {\n"),
                new Edit(rm, "#include \"/include/utility/space_conversion.glsl\"\n",
                        "#include \"/include/utility/space_conversion.glsl\"\n\n" + fogInclude),
                new Edit(rm, "        vec2 density = air_fog_density(world_pos) * step_length;\n",
                        "        vec2 density = air_fog_density(world_pos) * step_length;\n"
                                + "        density.y += td_photon_fog_density(world_pos, world_start_pos, step_length, "
                                + "fog_params.mie_extinction_coeff.x, td_fog_outdoors(max(sky ? 0.0 : skylight, eye_skylight))); " + tag),
                new Edit("shaders/include/fog/overworld/constants.glsl", "const float air_fog_volume_top = 320.0;\n",
                        "#define air_fog_volume_top td_fog_volume_top(320.0) " + tag),
                new Edit(an, "#include \"/include/utility/phase_functions.glsl\"\n",
                        "#include \"/include/utility/phase_functions.glsl\"\n\n" + fogInclude),
                new Edit(an, "    vec3 optical_depth = fog_params.rayleigh_scattering_coeff * airmass.x\n",
                        "    airmass.y += td_photon_fog_density_analytic(ray_origin_world, ray_direction_world, ray_length, "
                                + "fog_params.mie_extinction_coeff.x, td_fog_outdoors(skylight)); " + tag
                                + "    vec3 optical_depth = fog_params.rayleigh_scattering_coeff * airmass.x\n"))));
        patches.add(new Patch("plants swaying with the wind", List.of(new Edit("shaders/include/vertex/displacement.glsl",
                "    const float wind_angle = 30.0 * degree;\n",
                "    " + tag
                        + "    if (uWeatherActive > 0.5) {\n"
                        // Photon's world_pos is Iris' shifted cameraPosition + scene position: the sway takes the true
                        // position, wrapped to its repeat in integer maths (precise far from the origin)
                        + "        return td_wind_displacement(td_world_unshift_wrapped(world_pos, cameraPosition, TD_WIND_REPEAT),\n"
                        + "            wind_strength / (0.25 + 0.66 * rainStrength), is_tall_plant_top_vertex);\n"
                        + "    }\n\n"
                        + "    const float wind_angle = 30.0 * degree;\n"))));
        // The crowns of living trees (palm leaves, rosettes, low shrubs) are one block of their own each, which Photon
        // cannot know: they sway and let light through as leaves do. A leaf of a palm is a row of quads, so all of it has
        // to move by its place in the world; moving the tops only, as for grass, would tear it apart. Seedlings are plants.
        String bp = "shaders/block.properties";
        patches.add(new Patch("palm crowns and shrubs of living trees sway as leaves", List.of(
                new Edit(bp, "block.10005 = tags_leaves ", "block.10005 = terrain-diffusion-mc:crown tags_leaves "),
                new Edit(bp, "block.10002 = tags_small_plants ", "block.10002 = terrain-diffusion-mc:seedling tags_small_plants "))));
        // Rain and snow slant with the wind (#67): the mod already shears the vanilla weather geometry on the CPU
        // (PrecipSlant), which Photon's gbuffers_weather draws as it is, so Photon's own fixed 30-degree tilt is
        // skipped while the mod's slant is on (uPrecipSlant.w); without the weather or with the setting off,
        // Photon tilts its rain as before. Guarded: a Photon without SLANTED_RAIN keeps the mod's slant alone.
        String wv = "shaders/program/gbuffers_weather.vsh";
        patches.add(new Patch("rain and snow slant with the wind", List.of(
                Edit.present(wv, "#include \"/include/global.glsl\"\n"),
                Edit.absent(wv, "uPrecipSlant"),
                new Edit(wv, "#ifdef SLANTED_RAIN\n    const float rain_tilt_amount = 0.25;\n",
                        "#ifdef SLANTED_RAIN\n    " + tag + "    if (uPrecipSlant.w < 0.5) {\n    const float rain_tilt_amount = 0.25;\n"),
                new Edit(wv, "    view_pos = transform(gbufferModelView, scene_pos);\n#endif\n",
                        "    view_pos = transform(gbufferModelView, scene_pos);\n    }\n#endif\n"))));
        // Wind waves on the sea and lakes: Photon's three short sines on a repeating noise texture (it tiles every
        // 143 blocks, in a fixed direction whatever the wind) are replaced on still overworld water by the weather's
        // sea state, a non-repeating sum of trochoids (td_photon_waves.glsl, td_photon_water_normal.glsl). One
        // rename covers the near water and the distant (DH, Voxy) water; the call sites hand over the
        // exact scene position, the tangent frame, the pixel's footprint and the water's depth, and take back
        // roughness and foam. The pixel's footprint is taken before Photon's water branch (derivatives need uniform
        // control flow). Guarded: the camera's unshifted
        // position is declared by the glue, and no file of the pack may declare it.
        String wn = "shaders/include/surface/water_normal.glsl", gt = "shaders/program/gbuffers_all_translucent.fsh";
        String dw = "shaders/include/misc/distant_water.glsl", sh = "shaders/program/shadow.fsh";
        patches.add(new Patch("wind waves on the sea and lakes", List.of(
                Edit.absent(wn, "td_photon_get_water_normal"),
                Edit.absent(ANY_FILE, "cameraPositionInt"),
                Edit.absent(ANY_FILE, "cameraPositionFract"),
                new Edit(gt, "    bool is_water = material_mask == MATERIAL_WATER;\n",
                        "    float td_wave_fp = max(length(dFdx(position_scene)), length(dFdy(position_scene))); " + tag
                                + "#if defined PROGRAM_GBUFFERS_WATER\n"
                                + "    vec2 td_light = material_mask == MATERIAL_WATER && td_waves_on() ? td_fall_light(light_levels, position_scene, tbn[2]) : light_levels;\n"
                                + "#define light_levels td_light\n#endif\n"
                                + "    bool is_water = material_mask == MATERIAL_WATER;\n"),
                new Edit(wn, "vec3 get_water_normal(\n", "vec3 td_photon_get_water_normal(\n"),
                new Edit(wn, "vec2 get_water_parallax_coord(\n", "vec2 td_photon_get_water_parallax_coord(\n"),
                new Edit(wn, "#endif // INCLUDE_MISC_WATER_NORMAL\n",
                        tag + "#include \"/include/td/td_photon_water_normal.glsl\"\n\n#endif // INCLUDE_MISC_WATER_NORMAL\n"),
                new Edit(gt, "#ifdef WATER_PARALLAX\n            vec3 direction_tangent = direction_world * tbn_fixed;\n",
                        "            " + tag
                                + "            td_wave_context(position_scene, tbn_fixed, td_wave_fp,\n"
                                + "                isEyeInWater == 1 ? -1.0 : td_wave_way * abs(direction_world.y), light_levels.y);\n"
                                + "#ifdef WATER_PARALLAX\n            vec3 direction_tangent = direction_world * tbn_fixed;\n"),
                new Edit(gt, "            normal = tbn_fixed * normal_tangent;\n",
                        "            normal = tbn_fixed * normal_tangent;\n            td_wave_material(material, fragment_color.a); " + tag
                                + "            if (td_fall_level) layer_dist = max(layer_dist + length(position_scene) - length(td_fall_scene), 0.1);\n"
                                + "            layer_dist = td_wave_falls ? td_fall_deep : mix(layer_dist, min(layer_dist, 3.5), td_fall_lip);\n"),
                // (the sides of a fall's blocks are lit as the smooth sheet that is drawn on them)
                new Edit(gt, "    // Shadows\n\n#ifndef NO_NORMAL\n",
                        "#if defined PROGRAM_GBUFFERS_WATER " + tag + "    mat3 td_tbn = mat3(tbn[0], tbn[1], td_fall_found || td_fall_level ? td_fall_side : tbn[2]);\n"
                                + "    vec3 td_at = td_fall_found || td_fall_level ? td_fall_scene : position_scene;\n#define tbn td_tbn\n#define position_scene td_at\n#endif\n\n"
                                + "    // Shadows\n\n#ifndef NO_NORMAL\n"),
                // (Photon's shadow falls whole where a side turns away from the light; the sheet has round corners, and there it comes on slowly)
                new Edit(gt, "    // Diffuse lighting\n",
                        "#if defined PROGRAM_GBUFFERS_WATER\n    if (td_fall_found) shadows *= td_fall_turned(td_fall_side, light_dir); " + tag + "#endif\n\n    // Diffuse lighting\n"),
                new Edit(gt, "    if (material.ssr_multiplier > eps) {\n",
                        "    td_wave_reflection_material(material, normal); " + tag + "    if (material.ssr_multiplier > eps) {\n"),
                new Edit(gt, "    // Fog\n\n    vec4 fog = common_fog(length(position_scene), false);\n",
                        "#if defined PROGRAM_GBUFFERS_WATER\n    if (is_water) td_water_through = 1.0 - fragment_color.a;\n"
                                + "    if (is_water) fragment_color.a = td_wave_falls ? td_fall_film : mix(fragment_color.a, 1.0, max(td_wave_foam, 0.85 * td_fall_lip)); " + tag
                                + "#endif\n\n    // Fog\n\n    vec4 fog = common_fog(length(position_scene), false);\n"),
                // (the sea far out by the same reckoning as near: the light comes up through it bent, td_water_bent)
                new Edit(dw, "    // Water absorption approx (must match gbuffers_water)\n",
                        "    float td_straight = layer_distance; " + tag
                                + "    if (td_waves_on() && isEyeInWater != 1 && flat_normal.y > 0.99 && direction_world.y < 0.0)\n"
                                + "        layer_distance = mix(td_water_bent(layer_distance, -direction_world.y), layer_distance, smoothstep(1.5, 2.5, abs(position_world.y - uSeaLevelY)));\n\n"
                                + "    // Water absorption approx (must match gbuffers_water)\n"),
                new Edit(dw, "#ifdef WATER_WAVES\n    if (flat_normal.y > eps) {\n",
                        "    td_wave_context(water_surface_pos - cameraPosition, tbn, -1.0, td_straight * abs(direction_world.y),\n"
                                + "        light_levels.y); " + tag + "#ifdef WATER_WAVES\n    if (flat_normal.y > eps) {\n"),
                new Edit(dw, "get_specular_highlight(water_material, NoL, NoV, NoH, LoV, LoH)",
                        "get_specular_highlight(td_wave_water_material(false), NoL, NoV, NoH, LoV, LoH)"),
                new Edit(dw, "    mat3 new_tbn = get_tbn_matrix(normal);\n",
                        "    Material td_mirror = water_material; " + tag + "    if (flat_normal.y > eps) td_wave_reflection_material(td_mirror, normal);\n"
                                + "    mat3 new_tbn = get_tbn_matrix(normal);\n"),
                new Edit(dw, "        += get_specular_reflections(\n               water_material,\n", "        += get_specular_reflections(\n               td_mirror,\n"),
                // Photon draws its caustics into the shadow map as they fall five blocks under the surface: the weather's waves
                // draw theirs where the light lands (td_photon_caustics.glsl)
                new Edit(sh, "    // TBN matrix for a face pointing directly upwards\n    const mat3 tbn = ",
                        "    if (td_waves_on()) return 1.0; " + tag + "    // TBN matrix for a face pointing directly upwards\n    const mat3 tbn = "))));
        // The water's surface heaves with the longest of those waves (td_photon_heave.glsl) instead of Photon's one
        // sine, which ran along x and the vertical (world_pos.xy) rather than x and z: fixed for Photon's own too.
        String disp = "shaders/include/vertex/displacement.glsl";
        patches.add(new Patch("the water's surface heaves with the waves", List.of(
                Edit.present(wn, "vec3 td_photon_get_water_normal(\n"),
                new Edit(disp, "float get_water_displacement(vec3 world_pos, float skylight) {\n",
                        tag + "#include \"/include/td/td_photon_heave.glsl\"\n"
                                + "float td_photon_get_water_displacement(vec3 world_pos, float skylight);\n"
                                + "float get_water_displacement(vec3 world_pos, float skylight) {\n"
                                + "    if (td_waves_on()) return td_wave_heave(world_pos, skylight);\n"
                                + "    return td_photon_get_water_displacement(world_pos, skylight);\n"
                                + "}\n\n"
                                + "float td_photon_get_water_displacement(vec3 world_pos, float skylight) {\n"),
                new Edit(disp, "        world_pos.xy * wave_frequency,\n",
                        "        world_pos.xz * wave_frequency, /* " + "Terrain Diffusion: x and z (was x and the vertical) */\n"))));
        // Breaking waves: the mod draws the surf as a mesh of its own in the water program (SurfRenderer), its vertices
        // marked in at_tangent.w; they bring foam, air, thickness and a smooth normal in place of colour and light
        // (td_photon_surf.glsl). The way through the water ends where the wave does; spray is cut out; thin crests glow.
        String gv = "shaders/program/gbuffers_all_translucent.vsh";
        patches.add(new Patch("breaking waves and running rivers", List.of(
                Edit.present(wn, "vec3 td_photon_get_water_normal(\n"),
                Edit.absent(gv, "at_midBlock"),
                new Edit(gv, "flat out mat3 tbn;\n",
                        "flat out mat3 tbn;\n\n#if defined PROGRAM_GBUFFERS_WATER " + tag
                                + "out vec4 td_surf0;\nout vec4 td_surf1;\nout vec3 td_surf_normal;\nout vec2 td_surf_drift;\nout vec3 td_surf_bed;\nout float td_surf_thrown;\n#endif\n"),
                new Edit(gv, "attribute vec2 mc_midTexCoord;\n",
                        "attribute vec2 mc_midTexCoord;\n#if defined PROGRAM_GBUFFERS_WATER " + tag + "attribute vec4 at_midBlock;\n#endif\n"),
                // (falling water: the upper edge of its smooth sheet)
                new Edit(gv, "#include \"/include/vertex/displacement.glsl\"\n",
                        "#include \"/include/vertex/displacement.glsl\"\n#if defined PROGRAM_GBUFFERS_WATER " + tag
                                + "#include \"/include/td/td_photon_fall.glsl\"\n#endif\n"),
                new Edit(gv, "#if defined PROGRAM_GBUFFERS_WATER\n    // Fix issue where the normal of the bottom of the water surface is flipped\n",
                        "#if defined PROGRAM_GBUFFERS_WATER\n    if (material_mask == MATERIAL_WATER && td_surf1.z < 0.5) td_fall_corner(position_scene, tbn); " + tag
                                + "    // Fix issue where the normal of the bottom of the water surface is flipped\n"),
                new Edit(gv, "    tbn = get_tbn_matrix();\n",
                        "    tbn = get_tbn_matrix();\n#if defined PROGRAM_GBUFFERS_WATER " + tag
                                + "#include \"/include/td/td_photon_surf_vertex.glsl\"\n#endif\n"),
                new Edit(gt, "    // Get material and normal\n",
                        "#if defined PROGRAM_GBUFFERS_WATER " + tag
                                + "    td_surf_eye = length(position_scene);\n"
                                + "    td_surf_layer(layer_dist, direction_world, material_mask == MATERIAL_WATER && tbn[2].y > 0.99);\n"
                                + "    td_fall_way = layer_dist;\n"
                                + "    if (td_surf_gone() || material_mask == MATERIAL_WATER && !td_surf_on() && td_fall_hidden(position_scene, tbn[2], isEyeInWater != 1)) { discard; return; }\n"
                                + "    if (material_mask == MATERIAL_WATER && td_wake_behind(position_scene)) { discard; return; }\n"
                                + "#endif\n\n    // Get material and normal\n"),
                new Edit(gt, "    // Specular reflections\n",
                        "#if defined PROGRAM_GBUFFERS_WATER " + tag
                                + "    if (is_water) fragment_color.rgb += td_surf_glow(light_color * shadows * cloud_shadows,\n"
                                + "        ambient_color * light_levels.y, LoV, NoL, biome_water_coeff(srgb_eotf_inv(tint.rgb) * rec709_to_working_color));\n"
                                + "#endif\n\n    // Specular reflections\n"),
                new Edit(gt, "    // Fog\n\n    vec4 fog = common_fog(length(position_scene), false);\n",
                        "#if defined PROGRAM_GBUFFERS_WATER " + tag
                                + "    if (is_water) td_surf_out(fragment_color, layer_dist);\n"
                                + "    if (is_water) normal_tangent.xy *= td_surf_bent;\n"
                                + "#endif\n\n    // Fog\n\n    vec4 fog = common_fog(length(position_scene), false);\n"))));
        // Water takes the red out of the light first (td_photon_water_colour.glsl): what is seen through it, and the sun's
        // light on the ground under it, by the way each really went through it.
        String c1 = "shaders/program/c1_blend_layers.fsh", pcss = "shaders/include/lighting/shadows/pcss.glsl";
        String colour = "#include \"/include/td/td_photon_water_colour.glsl\"\n\n";
        patches.add(new Patch("the colours water lets through", List.of(
                Edit.present(gt, "    if (is_water) td_water_through = 1.0 - fragment_color.a;\n"),
                new Edit(gt, "    refraction_data.zw = split_2x8(normal_tangent.y * 0.5 + 0.5);\n",
                        "    refraction_data.zw = split_2x8(normal_tangent.y * 0.5 + 0.5);\n"
                                + "    refraction_data = td_water_note(refraction_data, td_water_through, is_water); " + tag),
                new Edit(gt, "            + water_fog[0] * (1.0 + 6.0 * sqr(water_fog[1]))\n", "            + water_fog[0] * (1.0 + 6.0 * sqr(water_fog[1])) * td_surf_inside()\n"),
                new Edit(c1, "vec3 blend_layers_with_fog(\n", colour + "vec3 blend_layers_with_fog(\n"),
                new Edit(c1, "    // Blend layers\n\n    fragment_color = blend_layers_with_fog(",
                        "    // Blend layers\n\n    if (is_translucent) fragment_color *= td_water_seen(refraction_data); " + tag
                                + "    fragment_color = blend_layers_with_fog("),
                new Edit(c1, "= fragment_color * (1.0 - water_color.a) + water_color.rgb;",
                        "= fragment_color * (1.0 - water_color.a) * td_water_more(max(1.0 - water_color.a, 0.25)) + water_color.rgb;"))));
        patches.add(new Patch("sunlight under water by its depth", List.of(
                new Edit(sh, "vec3 biome_water_coeff(vec3 biome_water_color) {\n", colour + "vec3 biome_water_coeff(vec3 biome_water_color) {\n"),
                new Edit(sh, "            rcp(255.0) /* 0 is reserved */,\n            1.0\n        );\n",
                        "            rcp(255.0) /* 0 is reserved */,\n            1.0\n        );\n"
                                + "        shadowcolor0_out = td_water_shadow_mark(shadowcolor0_out, true); " + tag),
                new Edit(sh, "        shadowcolor0_out *= step(base_color.a, 1.0 - rcp(255.0));\n",
                        "        shadowcolor0_out *= step(base_color.a, 1.0 - rcp(255.0));\n"
                                + "        shadowcolor0_out = td_water_shadow_mark(shadowcolor0_out, false); " + tag),
                new Edit(pcss, "const ivec2[9] blur_kernel_offsets_3x3 = ivec2[9](\n",
                        colour + "#ifdef WATER_CAUSTICS\n#include \"/include/td/td_photon_caustics.glsl\"\n#endif\n\nconst ivec2[9] blur_kernel_offsets_3x3 = ivec2[9](\n"),
                new Edit(pcss, "    vec3 color = texelFetch(shadowcolor0, texel, 0).rgb * 4.0;\n",
                        "    vec3 color = td_water_shadow_light(texelFetch(shadowcolor0, texel, 0).rgb, " + tag
                                + "        (shadow_screen_pos.z - depth) * -2.0 * shadowProjectionInverse[2].z * rcp(SHADOW_DEPTH_SCALE)) * 4.0;\n"),
                new Edit(pcss, "        vec3 color = texelFetch(shadowcolor0, texel, 0).rgb;\n",
                        "        vec3 color = td_water_shadow_light(texelFetch(shadowcolor0, texel, 0).rgb, " + tag
                                + "            (shadow_screen_pos_translucent.z - depth) * -2.0 * shadowProjectionInverse[2].z * rcp(SHADOW_DEPTH_SCALE));\n"),
                new Edit(pcss, "    vec3 shadow = shadow_basic(shadow_screen_pos);\n#endif\n\n    return shadow;\n",
                        "    vec3 shadow = shadow_basic(shadow_screen_pos);\n#endif\n\n#ifdef WATER_CAUSTICS " + tag
                                + "    shadow *= td_caustics(scene_pos, td_water_way * light_dir.y, light_dir);\n#endif\n\n    return shadow;\n"))));
        patches.add(new Patch("clouds to the edge of the drawn world", List.of(new Edit("shaders/include/sky/clouds/cumulus.glsl",
                "    const float max_ray_length = 2e4;\n",
                "    float max_ray_length = td_active() ? max(2e4, td_cloud_reach() * CLOUDS_SCALE) : 2e4; " + tag))));
        patches.add(new Patch(CURVE, curveEdits(tag)));
        patches.add(new Patch(FAR, farEdits(tag)));
        // the world's scale and sea level as Photon's defaults (both stay options in its menu)
        String scale = String.format(Locale.ROOT, "%.1f", Math.max(1f, Math.min(60f, metresPerBlock)));
        String sea = String.format(Locale.ROOT, "%.1f", (float) seaLevel);
        patches.add(new Patch("cloud scale " + scale + " m per block, sea level " + sea, List.of(
                new Edit("shaders/settings.glsl", "  #define CLOUDS_SCALE 10.0 // [",
                        "  #define CLOUDS_SCALE " + scale + " // [" + (" 1.0 2.0 3.0 4.0 5.0 6.0 7.0 8.0 9.0 10.0 11.0 12.0 13.0 14.0 15.0 ".contains(" " + scale + " ") ? "" : scale + " ")),
                new Edit("shaders/settings.glsl", "  #define SEA_LEVEL 63.0 // [",
                        "  #define SEA_LEVEL " + sea + " // [" + (" -60.0 4.0 63.0 ".contains(" " + sea + " ") ? "" : sea + " ")))));
        // Photon takes an eye deeper than Minecraft's sea (63), with little skylight, for one in a cave, and lets the sky go black over it: where the sea lies lower that is a player
        // on dry land under a tree
        patches.add(new Patch("caves begin at sea level " + sea, List.of(new Edit("shaders/shaders.properties", "smooth(clamp((63.0 - eyeAltitude) / (63.0 - 50.0), 0.0, 1.0)",
                "smooth(clamp((" + sea + " - eyeAltitude) / (63.0 - 50.0), 0.0, 1.0)"))));
        return patches;
    }

    /**
     * The mod's own distant view (client/far), on while TD_FAR_VIEW is defined, never beside Distant Horizons or Voxy
     * (client/far/FarView): one more far-land mod where the pack asks for one, and the program that draws it under the
     * one name Iris loads for far land from every pack. Written by the mod; nothing of either mod is in it.
     */
    private static List<Edit> farEdits(String tag) {
        String c1 = "shaders/program/c1_blend_layers.fsh", support = "shaders/include/misc/lod_mod_support.glsl", dh = "#ifdef DISTANT_HORIZONS\n";
        String either = "#if defined DISTANT_HORIZONS || defined TD_FAR_VIEW " + tag;
        List<Edit> edits = new ArrayList<>(List.of(
                new Edit("shaders/include/global.glsl", "#if defined DISTANT_HORIZONS || defined VOXY\n#define LOD_MOD_ACTIVE\n",
                        "#if defined DISTANT_HORIZONS || defined VOXY || defined TD_FAR_VIEW " + tag + "#define LOD_MOD_ACTIVE\n"),
                new Edit(support, "#else\n#define combined_near near\n",
                        "#elif defined TD_FAR_VIEW " + tag + "#include \"/include/td/td_photon_far.glsl\"\n#else\n#define combined_near near\n"),
                new Edit(c1, dh + "uniform sampler2D colortex1; // distant water gbuffer\n", either + "uniform sampler2D colortex1; // distant water gbuffer\n"),
                new Edit(c1, dh + "            uint material_mask", either + "            uint material_mask")));
        // where its ground is not made yet: the sky just over the horizon there, clouds and all, goes on downwards, and the land and the water before it take on its colour
        String d4 = "shaders/program/d4_deferred_shading.fsh", on = "#if defined TD_FAR_VIEW && defined WORLD_OVERWORLD " + tag;
        String lod = "#include \"/include/misc/lod_mod_support.glsl\"\n", air = lod + "#ifdef TD_FAR_VIEW " + tag + "#include \"/include/td/td_photon_far_air.glsl\"\n#endif\n";
        String sky = "            clouds_apparent_distance\n        );\n#else\n        fragment_color = draw_sky(direction_world);\n#endif\n";
        String shift = "        // Apply purkinje shift\n\n        fragment_color = purkinje_shift(fragment_color, light_levels);\n";
        String water = "td_water_more(max(1.0 - water_color.a, 0.25)) + water_color.rgb;\n";
        edits.add(new Edit(d4, lod, air));
        edits.add(new Edit(d4, sky, sky + on + """
                        float td_haze = td_far_haze(direction_world);
                        if (td_haze > 0.0) fragment_color = mix(fragment_color, td_far_air(direction_world), td_haze);
                #endif
                """));
        edits.add(new Edit(d4, shift, on + """
                        float td_dim = is_lod ? td_far_dim(position_scene.xz) : 0.0;
                        if (td_dim > 0.0) fragment_color = mix(fragment_color, mix(atmosphere, td_far_air(direction_world), td_far_haze(direction_world)), td_dim);
                #endif

                """ + shift));
        // The pack reads far land's depth from one texture with the game's (near plane 0.05 blocks), whose numbers are 5 blocks apart at 2 km and 30 at 5 km: the land's own depth is
        // exact. Hollows of 6 blocks are nothing cells of 30 m could have; looked for in that depth they were stripes.
        String place = "    vec3 position_scene = view_to_scene_space(position_view);\n", ao = "shaders/program/d3_ao.fsh", gtao = "shaders/include/lighting/ao/gtao.glsl";
        String mean = "    // Temporal accumulation\n", none = "    bent_normal = vec3(0.0);\n", far = "#ifdef TD_FAR_VIEW " + tag;
        edits.add(new Edit(d4, place, far + "    if (is_lod) position_view = screen_to_view_space(lod_projection_matrix_inverse, vec3(uv, depth_lod), true);\n#endif\n" + place));
        edits.add(new Edit(ao, mean, far + "    if (is_lod) {\n        ao = vec2(1.0, 0.0);\n        bent_normal = view_normal;\n    }\n#endif\n\n" + mean));
        edits.add(new Edit(gtao, none, none + far + "    if (is_lod) return vec2(1.0, 0.0);\n#endif\n"));
        edits.add(new Edit(c1, lod, air));
        // that haze is the air's colour already: the pack's own fog, which ends at the horizon like a table's edge where no ground stops it, is not laid over it once more
        String vl = "            fog_scattering = fog[0];\n            fog_transmittance = fog[1];\n", plain = "            eye_skylight,\n            1.0\n        );\n\n        fragment_color *= analytic_fog[1];\n";
        edits.add(new Edit("shaders/program/c0_vl.fsh", vl, vl + on + """
                            float td_air = td_far_haze(normalize(scene_pos)) * (depth0 == 1.0 ? 1.0 : is_lod ? td_far_dim(scene_pos.xz) : 0.0);
                            fog_scattering *= 1.0 - td_air;
                            fog_transmittance = mix(fog_transmittance, vec3(1.0), td_air);
                #endif
                """));
        edits.add(new Edit(c1, plain, "            eye_skylight,\n            1.0\n        );\n\n#ifdef TD_FAR_VIEW " + tag + """
                        float td_air = td_far_haze(direction_world) * (is_sky ? 1.0 : front_is_lod_terrain ? td_far_dim(front_position_scene.xz) : 0.0);
                        analytic_fog[0] *= 1.0 - td_air;
                        analytic_fog[1] = mix(analytic_fog[1], vec3(1.0), td_air);
                #endif
                """ + "        fragment_color *= analytic_fog[1];\n"));
        edits.add(new Edit(c1, water, water + on + """
                                float td_dim = td_far_dim(lod_position_world.xz - cameraPosition.xz);
                                if (td_dim > 0.0) fragment_color = mix(fragment_color, td_far_air(direction_world), td_dim);
                #endif
                """));
        for (String what : new String[]{"dh_terrain.vsh", "dh_terrain.fsh", "dh_water.vsh", "dh_water.fsh"}) {
            String own = "#include \"/program/" + what + "\"\n";
            edits.add(new Edit("shaders/world0/" + what, own, "#ifdef TD_FAR_VIEW " + tag + (what.contains("water") ? "#define TD_FAR_SEA\n" : "") + "#include \"/include/td/td_photon_far_"
                    + (what.endsWith("vsh") ? "vertex" : "fragment") + ".glsl\"\n#else\n" + own + "#endif\n"));
        }
        return edits;
    }

    /**
     * World Curvature: what is far away is drawn lower, as on the round Earth (td_drop in td_weather.glsl has the one
     * formula). Photon's own positions stay those of the flat world, so its shadow map, light volume, waves and noises
     * need no change. Only the way to the screen sinks: every vertex program that draws something in the world (not the
     * hand, not the sky). A position read back from the depth buffer is the sunken one: right for directions, the
     * screen-space reflections, shadows and occlusion; raised again where Photon asks what lies there (shadow map,
     * puddles, waves, sea level, the height of the fog). The frame before had another eye and so another drop: the
     * reprojection takes the drop out and puts the other in, so nothing smears. All of it or nothing.
     */
    private static List<Edit> curveEdits(String tag) {
        String p = "shaders/program/", i = "shaders/include/";
        String solid = p + "gbuffers_all_solid", transl = p + "gbuffers_all_translucent", conv = i + "utility/space_conversion.glsl";
        String toView = "    vec3 view_pos = scene_to_view_space(pos);\n", clip = "    vec4 clip_pos = project(gl_ProjectionMatrix, view_pos);\n";
        String plain = "    vec3 view_pos = transform(gl_ModelViewMatrix, gl_Vertex.xyz);\n";
        String sunk = "    vec3 view_pos = td_sink_view(transform(gl_ModelViewMatrix, gl_Vertex.xyz), gbufferModelView);\n";
        String taa = "uniform vec2 taa_offset;\n", view = "uniform vec2 taa_offset;\nuniform mat4 gbufferModelView;\n";
        String dhClip = "    vec4 clip_pos = dhProjection * vec4(pos, 1.0);\n";
        String dhSunk = "    vec4 clip_pos = dhProjection * vec4(td_sink_view(pos, gbufferModelView), 1.0);\n";
        String line = "        = projectionMatrix * view_scale * modelViewMatrix * line_pos_%s;\n";
        String lineSunk = "        = projectionMatrix * view_scale * vec4(td_sink_view((modelViewMatrix * line_pos_%s).xyz, gbufferModelView), 1.0);\n";
        String d4 = p + "d4_deferred_shading.fsh", c1 = p + "c1_blend_layers.fsh", rm = i + "fog/overworld/raymarched.glsl";
        String an = i + "fog/overworld/analytic.glsl", basic = p + "gbuffers_basic.vsh", damaged = p + "gbuffers_damagedblock.vsh";
        return List.of(
                // drawn on the round Earth
                new Edit(solid + ".vsh", toView, "#if defined PROGRAM_GBUFFERS_HAND " + tag + toView + "#else\n"
                        + "    vec3 view_pos = scene_to_view_space(td_sink(pos));\n#endif\n"),
                new Edit(transl + ".vsh", "    position_view = scene_to_view_space(position_scene);\n",
                        "#if defined PROGRAM_GBUFFERS_HAND_WATER " + tag + "    position_view = scene_to_view_space(position_scene);\n#else\n"
                                + "    position_view = scene_to_view_space(td_sink(position_scene));\n#endif\n"),
                new Edit(p + "gbuffers_armor_glint.vsh", toView, "    vec3 view_pos = scene_to_view_space(td_sink(pos)); " + tag),
                Edit.absent(basic, "gbufferModelView"),
                new Edit(basic, taa, view + tag),
                new Edit(basic, String.format(line, "start"), String.format(lineSunk, "start")),
                new Edit(basic, String.format(line, "end"), String.format(lineSunk, "end")),
                new Edit(basic, plain, sunk),
                Edit.absent(damaged, "gbufferModelView"),
                new Edit(damaged, taa, view + tag),
                new Edit(damaged, plain, sunk),
                new Edit(p + "gbuffers_weather.vsh", clip, "    view_pos = td_sink_view(view_pos, gbufferModelView); " + tag + clip),
                Edit.present(p + "dh_terrain.vsh", "uniform mat4 gbufferModelView;\n"),
                new Edit(p + "dh_terrain.vsh", dhClip, dhSunk),
                Edit.present(p + "dh_water.vsh", "uniform mat4 gbufferModelView;\n"),
                new Edit(p + "dh_water.vsh", dhClip, dhSunk),
                // the blocks a ray is traced through (Photonics): the ray in the flat world, its depth on the screen
                new Edit(solid + ".fsh", "        world_pos - world_offset - 0.001f * block_normal, // Ray origin\n",
                        "        td_raise(scene_pos) + cameraPosition - world_offset - 0.001f * block_normal, " + tag),
                new Edit(solid + ".fsh", "    view_pos = scene_to_view_space(scene_pos);\n",
                        "    view_pos = scene_to_view_space(td_sink(scene_pos)); " + tag),
                // seen on the round Earth: directions from the sunken position, all else from the true one
                new Edit(d4, "        = normalize(position_scene - gbufferModelViewInverse[3].xyz);\n",
                        "        = normalize(position_scene - gbufferModelViewInverse[3].xyz);\n    " + tag
                                + "    position_scene = td_raise(position_scene);\n    position_world = position_scene + cameraPosition;\n"),
                new Edit(transl + ".fsh", "        = normalize(position_scene - gbufferModelViewInverse[3].xyz);\n",
                        "        = normalize(td_sink(position_scene) - gbufferModelViewInverse[3].xyz); " + tag),
                new Edit(transl + ".fsh", "    vec3 scene_back_pos = view_to_scene_space(view_back_pos);\n",
                        "    vec3 scene_back_pos = td_raise(view_to_scene_space(view_back_pos)); " + tag),
                new Edit(p + "dh_water.fsh", "    vec3 world_dir = normalize(scene_pos - gbufferModelViewInverse[3].xyz);\n",
                        "    vec3 world_dir = normalize(td_sink(scene_pos) - gbufferModelViewInverse[3].xyz); " + tag),
                new Edit(p + "dh_water.fsh", "    vec3 scene_back_pos = view_to_scene_space(view_back_pos);\n",
                        "    vec3 scene_back_pos = td_raise(view_to_scene_space(view_back_pos)); " + tag),
                new Edit(c1, "    vec3 front_position_world = front_position_scene + cameraPosition;\n",
                        "    vec3 front_position_world = (min(front_depth, front_depth_lod) < 1.0 ? td_raise(front_position_scene)\n"
                                + "        : front_position_scene) + cameraPosition; " + tag),
                new Edit(c1, "        = view_to_scene_space(back_position_view) + cameraPosition;\n",
                        "        = (is_sky ? view_to_scene_space(back_position_view) : td_raise(view_to_scene_space(back_position_view)))\n"
                                + "        + cameraPosition; " + tag),
                new Edit(c1, "                    = view_to_scene_space(lod_position_view) + cameraPosition;\n",
                        "                    = td_raise(view_to_scene_space(lod_position_view)) + cameraPosition; " + tag),
                new Edit(i + "lighting/specular_lighting.glsl", "            hit_pos_scene + cameraPosition,\n",
                        "            td_raise(hit_pos_scene) + cameraPosition, " + tag),
                new Edit(i + "surface/edge_highlight.glsl", "    vec3 sample_pos = scene_to_view_space(center_pos + offset);\n",
                        "    vec3 sample_pos = scene_to_view_space(td_sink(center_pos + offset)); " + tag),
                new Edit(conv, "        = transform(gbufferPreviousModelView, scene_pos + camera_offset);\n",
                        "        = transform(gbufferPreviousModelView, td_sink(td_raise(scene_pos) + camera_offset)); " + tag),
                // the air: its density by the height over the round Earth
                new Edit(rm, "vec2 air_fog_density(vec3 world_pos) {\n",
                        "vec2 air_fog_density(vec3 world_pos) {\n    world_pos.y += td_drop(world_pos.xz - cameraPosition.xz); " + tag),
                new Edit(rm, "    float distance_to_lower_plane\n        = (air_fog_volume_bottom - eyeAltitude) / world_dir.y;\n",
                        "    " + tag + "#ifdef LOD_MOD_ACTIVE\n    float td_edge = float(lod_render_distance);\n#else\n    float td_edge = far;\n#endif\n"
                                + "    float distance_to_lower_plane\n        = (air_fog_volume_bottom - td_drop(vec2(td_edge, 0.0)) - eyeAltitude) / world_dir.y;\n"),
                new Edit(an, "    ray_length = sky ? fog_end : ray_length;\n",
                        "    ray_length = sky ? fog_end : ray_length;\n    " + tag
                                + "    if (sky) ray_direction_world.y += td_drop(ray_direction_world.xz * ray_length) / ray_length;\n"));
    }

    static Result patchPhoton(Path pack, float metresPerBlock, int seaLevel) throws IOException {
        String name = pack.getFileName().toString();
        String base = name.toLowerCase(Locale.ROOT).endsWith(".zip") ? name.substring(0, name.length() - 4) : name;
        Path out = pack.resolveSibling(base + SUFFIX);
        String settings = metresPerBlock + "/" + seaLevel;
        if (upToDate(out, pack) && settings.equals(markerSettings(out))) {
            return new Result(name, out.getFileName().toString(), "up to date", List.of());
        }
        Map<String, byte[]> files = read(pack);
        if (!files.containsKey("shaders/include/sky/clouds/coverage_map.glsl")
                || !files.containsKey("shaders/include/global.glsl")) {
            return null;   // not Photon (or a version too different to patch)
        }
        List<String> applied = new ArrayList<>(), skipped = new ArrayList<>();
        for (Patch patch : photonPatches(metresPerBlock, seaLevel)) {
            Map<String, String> changed = new LinkedHashMap<>();
            boolean ok = true;
            for (Edit e : patch.edits()) {
                if (ANY_FILE.equals(e.file())) {
                    // a guard over every shader source (as patched so far)
                    for (Map.Entry<String, byte[]> f : files.entrySet()) {
                        String fn = f.getKey();
                        if (fn.startsWith("shaders/include/td/")) continue;   // the mod's own includes
                        if (!fn.startsWith("shaders/") || !(fn.endsWith(".glsl") || fn.endsWith(".fsh") || fn.endsWith(".vsh")
                                || fn.endsWith(".gsh") || fn.endsWith(".csh") || fn.endsWith(".tcs") || fn.endsWith(".tes"))) continue;
                        String t = changed.containsKey(fn) ? changed.get(fn) : text(f.getValue());
                        if (t != null && t.contains(e.anchor())) {
                            ok = false;
                            break;
                        }
                    }
                    if (!ok) break;
                    continue;
                }
                String text = changed.containsKey(e.file()) ? changed.get(e.file()) : text(files.get(e.file()));
                if (text == null) {
                    ok = false;
                    break;
                }
                text = text.replace("\r\n", "\n");
                int at = text.indexOf(e.anchor());
                if (e.replacement() == null) {
                    if (at >= 0) {
                        ok = false;
                        break;
                    }
                    continue;
                }
                if (at < 0 || text.indexOf(e.anchor(), at + 1) >= 0) {
                    ok = false;
                    break;
                }
                changed.put(e.file(), text.substring(0, at) + e.replacement() + text.substring(at + e.anchor().length()));
            }
            if (!ok) {
                skipped.add(patch.name());
                // without the shared include nothing else can work
                if (applied.isEmpty()) {
                    return new Result(name, null, "not patched: this Photon version is not supported", skipped);
                }
                continue;
            }
            changed.forEach((f, t) -> files.put(f, t.getBytes(StandardCharsets.UTF_8)));
            applied.add(patch.name());
        }
        files.put("shaders/include/td/td_weather.glsl", resource(INCLUDE[0]));
        for (String glue : PHOTON_GLUE) {
            files.put("shaders/include/td/" + glue.substring(glue.indexOf('/') + 1), resource(glue));
        }
        files.put(MARKER, marker(settings, applied, skipped));
        writeZip(out, files);
        return new Result(name, out.getFileName().toString(), "patched", skipped);
    }

    // --- files ----------------------------------------------------------------------------------

    private static volatile String stamp;

    /**
     * What a copy's marker must say to be current: {@link #VERSION} and a fingerprint of everything
     * the mod writes into a pack (the bundled shader files and the patch's edits), so a copy made by
     * any other build of the mod is rewritten.
     */
    static String stamp() throws IOException {
        String s = stamp;
        if (s != null) return s;
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        List<String> paths = new ArrayList<>(List.of(INCLUDE));
        paths.addAll(List.of(PHOTON_GLUE));
        paths.add("standalone/files.txt");
        for (String f : list("standalone/files.txt")) paths.add("standalone/" + f);
        for (String path : paths) {
            md.update(path.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            md.update(resource(path));
            md.update((byte) 0);
        }
        md.update(photonPatches(1f, 63).toString().getBytes(StandardCharsets.UTF_8));
        s = VERSION + "-" + HexFormat.of().formatHex(md.digest(), 0, 8);
        stamp = s;
        return s;
    }

    /** Whether {@code out} was written by this version of the mod after {@code source} last changed. */
    private static boolean upToDate(Path out, Path source) throws IOException {
        if (!Files.isRegularFile(out)) return false;
        String marker = readMarker(out);
        if (marker == null || !marker.startsWith("version " + stamp() + "\n")) return false;
        return source == null || newest(source).compareTo(Files.getLastModifiedTime(out)) <= 0;
    }

    private static String markerSettings(Path out) throws IOException {
        String marker = readMarker(out);
        if (marker == null) return null;
        for (String line : marker.split("\n")) if (line.startsWith("settings ")) return line.substring(9);
        return null;
    }

    /**
     * Whether a shader pack (zip or folder) is one this installer wrote, the standalone pack or a patched Photon, which
     * light from Iris's sunPosition / shadowLightPosition (the real sun): it holds the installer's marker file, whatever
     * it has been renamed to. If the pack cannot be read, its name decides.
     */
    public static boolean readsRealSun(Path pack) {
        try {
            if (Files.isDirectory(pack)) return Files.isRegularFile(pack.resolve(MARKER));
            if (Files.isRegularFile(pack)) {
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(pack.toFile())) {
                    return zip.getEntry(MARKER) != null;
                }
            }
        } catch (IOException | RuntimeException e) {
            // fall through to the name
        }
        String name = pack.getFileName() == null ? "" : pack.getFileName().toString();
        return name.equals(STANDALONE_NAME) || name.endsWith(SUFFIX);
    }

    /** How much of World Curvature a shader pack (zip or folder) draws, by the marker this installer wrote into it. */
    public static Curve curve(Path pack) {
        try {
            String marker = Files.isDirectory(pack) ? (Files.isRegularFile(pack.resolve(MARKER)) ? Files.readString(pack.resolve(MARKER)) : null)
                    : Files.isRegularFile(pack) ? readMarker(pack) : null;
            if (marker == null) return Curve.NONE;
            if (marker.contains("\napplied: " + CURVE + "\n")) return Curve.FULL;
            return marker.contains("\napplied: " + CURVE_REAL + "\n") ? Curve.REAL_ONLY : Curve.NONE;
        } catch (IOException | RuntimeException e) {
            return Curve.NONE;
        }
    }

    private static String readMarker(Path zip) throws IOException {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (e.getName().equals(MARKER)) return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            return null;
        }
        return null;
    }

    private static byte[] marker(String settings, List<String> applied, List<String> skipped) throws IOException {
        StringBuilder b = new StringBuilder("version " + stamp() + "\nsettings " + settings + "\n");
        b.append("Written by the Terrain Diffusion mod for use on this computer only. Do not share it:\n");
        b.append("the shader pack's licence may not allow redistributing changed copies.\n");
        for (String a : applied) b.append("applied: ").append(a).append('\n');
        for (String s : skipped) b.append("not applied (anchor not found): ").append(s).append('\n');
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static FileTime newest(Path source) throws IOException {
        if (!Files.isDirectory(source)) return Files.getLastModifiedTime(source);
        try (Stream<Path> s = Files.walk(source)) {
            return s.map(p -> {
                try {
                    return Files.getLastModifiedTime(p);
                } catch (IOException e) {
                    return FileTime.fromMillis(0);
                }
            }).max(FileTime::compareTo).orElse(FileTime.fromMillis(0));
        }
    }

    /** Every file of a pack (zip or folder), paths with '/' relative to the pack's root. */
    private static Map<String, byte[]> read(Path pack) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        if (Files.isDirectory(pack)) {
            try (Stream<Path> s = Files.walk(pack)) {
                for (Path p : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator) {
                    files.put(pack.relativize(p).toString().replace('\\', '/'), Files.readAllBytes(p));
                }
            }
        } else {
            try (ZipInputStream in = new ZipInputStream(Files.newInputStream(pack))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                    if (!e.isDirectory()) files.put(e.getName(), in.readAllBytes());
                }
            }
        }
        // a zip with everything inside one folder: use that folder as the root
        if (!files.containsKey("shaders/include/global.glsl")) {
            String prefix = null;
            for (String f : files.keySet()) {
                int at = f.indexOf("shaders/include/global.glsl");
                if (at > 0) prefix = f.substring(0, at);
            }
            if (prefix != null) {
                Map<String, byte[]> rooted = new LinkedHashMap<>();
                for (Map.Entry<String, byte[]> e : files.entrySet()) {
                    if (e.getKey().startsWith(prefix)) rooted.put(e.getKey().substring(prefix.length()), e.getValue());
                }
                return rooted;
            }
        }
        return files;
    }

    private static String text(byte[] bytes) {
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeZip(Path out, Map<String, byte[]> files) throws IOException {
        Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
        try (OutputStream o = Files.newOutputStream(tmp); ZipOutputStream zip = new ZipOutputStream(o)) {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static byte[] resource(String path) throws IOException {
        try (InputStream in = ShaderPackInstaller.class.getResourceAsStream(RESOURCES + path)) {
            if (in == null) throw new IOException("missing bundled file " + path);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            in.transferTo(b);
            return b.toByteArray();
        }
    }

    /** The lines of a bundled list file, without blanks and comments. */
    private static List<String> list(String path) throws IOException {
        List<String> out = new ArrayList<>();
        for (String line : new String(resource(path), StandardCharsets.UTF_8).split("\n")) {
            line = line.trim();
            if (!line.isEmpty() && !line.startsWith("#")) out.add(line);
        }
        return out;
    }
}
