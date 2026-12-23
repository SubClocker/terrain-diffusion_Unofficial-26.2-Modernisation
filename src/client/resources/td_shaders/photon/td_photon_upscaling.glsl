/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Photon draws its clouds at a quarter of the resolution, one pixel of every 4x4 block a frame
    (d1_clouds), and builds the full picture from the frames before (d2_clouds_upscaling). It
    assumes clouds lie far behind anything on the ground: each block takes the farthest depth in
    it, a pixel of terrain nearer than the clouds keeps none, and the frames before are carried
    along with Photon's own cloud wind. The weather's clouds hang low and their rain reaches the
    ground, so they lie in front of terrain and close to the player too. There the clouds of the
    sky, drawn for the sky pixels of a block, were laid over the trees and cacti in it, and the old
    frames, moved every frame by a wind that was not the weather's, dragged them sideways across
    the terrain and piled up while the player stood still (only moving or turning cleared them):
    a grey, dithered veil over everything with sky behind it.

    While the weather is on (its clouds, or Photon's with its storms), each pixel of a block is now drawn for its own depth
    (d1, td_photon_cloud_depth), and this upscaling takes over:
    - the sky follows the weather's own drift, at the distance of the cloud each pixel shows, or of the nearest
      one beside it; what an old frame shows of another cloud, nearer than that, is not taken;
    - a pixel of terrain keeps only the rain and cloud in front of that terrain: it follows the
      terrain as the camera moves (the rain does not drift away from it), or a cloud well in front of it, takes only what was drawn
      for terrain at about its own distance, and its history is held within what those show, so
      nothing of the sky can collect on it;
    - the history remembers whether a pixel was sky or terrain and how far, so a pixel that
      changes from one to the other starts afresh;
    - where the player was taken elsewhere, or the clouds are others at once (uCloudSkyBreak: the weather of a new
      place has come, or was changed by command), nothing of the old picture is kept: the pixels of that frame's
      sixteenth are drawn, the others filled from them until their own turn comes;
    - the last columns and rows of a picture that is not a multiple of four pixels wide or high are in no block of
      four and never drawn themselves: they follow the pixels beside them.
*/

uniform vec2 uCloudDriftStep;     // how far the weather's low clouds have drifted since the last frame (blocks, x and z)
uniform vec4 uCloudDriftStepMH;   // the same of the middle (xy) and the high (zw) layer
uniform float uCloudSkyBreak;     // 1 in the frame in which the weather is another at once (it comes, goes, or was changed by command)

// colortex12.y of a terrain pixel: this plus 8 log2(distance + 1) (in blocks); of the sky: its age
const float td_terrain_tag = 128.0;

// A clear pixel's cloud distance (blocks). (The buffers' floats are of 16 bits: Photon's 1e6 is infinite in them, and a mean
// or a blend with an infinite distance is none. Every clear sample among those round a pixel made its distance useless, just
// at the edges of the clouds: they were carried along at the distance of the cloud base's plane, off by up to a pixel a
// frame as the player moved, and drew a streak behind them.)
const float td_no_cloud = 6.0e4;
// A cloud in front of terrain is told from none by its distance: under this share of the terrain's
const float td_cloud_share = 0.7;

// So far in one frame (blocks) the player does not go but is taken: nothing of the old picture is of this place
const float td_leap = 100.0;

// Whether this frame shows another sky than the last one
bool td_new_sky() {
    return uCloudSkyBreak > 0.5 || distance(cameraPosition, previousCameraPosition) > td_leap;
}

float td_cloud_distance(float x, float transmittance) {
    return x > 0.0 && x < td_no_cloud && transmittance < 0.985 ? x : td_no_cloud;
}

vec2 td_pixel_uv(ivec2 px) {
    return (vec2(px) + 0.5) * view_pixel_size * rcp(taau_render_scale);
}

// How far the terrain seen in a full-resolution pixel is (blocks), or -1 for the sky
float td_pixel_distance(ivec2 px) {
    px = clamp(px, ivec2(0), ivec2(view_res * taau_render_scale) - 1);
    vec2 puv = td_pixel_uv(px);
    float d = texelFetch(depthtex1, px, 0).x;
#ifdef LOD_MOD_ACTIVE
    float dl = texelFetch(lod_depth_tex_shading, px, 0).x;
    if (is_lod_terrain(d, dl)) {
        return length(screen_to_view_space(vec3(puv, dl), true, true));
    }
#endif
    if (d >= 1.0) {
        return -1.0;
    }
    return length(screen_to_view_space(vec3(puv, d), true));
}

float td_encode_terrain(float dist) {
    return td_terrain_tag + 8.0 * log2(max(dist, 0.0) + 1.0);
}

float td_decode_terrain(float y) {
    return exp2((y - td_terrain_tag) / 8.0) - 1.0;
}

// How well what was drawn for terrain at sample_dist stands for terrain at dist (0..1)
float td_terrain_match(float sample_dist, float dist) {
    if (sample_dist < 0.0) {
        return 0.0;
    }
    return exp(-6.0 * abs(log((sample_dist + 1.0) / (dist + 1.0))));
}

// What was drawn for terrain at sample_dist, as if for terrain at dist: rain thickens with distance
vec4 td_to_distance(vec4 v, float sample_dist, float dist) {
    float t = clamp(v.a, 1e-3, 1.0);
    float t_new = pow(t, clamp((dist + 1.0) / (sample_dist + 1.0), 0.5, 2.0));
    v.rgb *= t < 0.999 ? (1.0 - t_new) / (1.0 - t) : 1.0;
    v.a = t_new;
    return v;
}

// The distance kept for a pixel that shows this much cloud: this frame's, else the old one's, else that of the clouds round it;
// never a mix of a cloud's and none. (A clear sample in a wisp that still shows left it without one: it stood still
// in the open sky while the cloud moved on, and thin tips were drawn out.)
float td_kept_distance(float transmittance, float now, float before, float around) {
    return transmittance >= 0.985 ? td_no_cloud
        : now < td_no_cloud ? now
        : before > 0.0 && before < td_no_cloud ? before : around;
}

// The nearest cloud the last frame showed in the 2 x 2 pixels round uv: before the sky (dist < 0), or before terrain at
// about this distance
float td_nearest_before(vec2 uv, float dist, out vec4 tags) {
    vec4 x = textureGather(colortex12, uv, 0);
    tags = textureGather(colortex12, uv, 1);
    float nearest = dist < 0.0 ? td_no_cloud : td_cloud_share * dist;
    if (min_of(x) < nearest) {
        for (int j = 0; j < 4; j++) {
            bool same_kind = dist < 0.0 ? tags[j] < td_terrain_tag - 0.5
                                        : tags[j] >= td_terrain_tag - 0.5 && td_terrain_match(td_decode_terrain(tags[j]), dist) > 0.5;
            if (x[j] > 0.0 && x[j] < nearest && same_kind) {
                nearest = x[j];
            }
        }
    }
    return nearest;
}

// Where the clouds reach blocks off along world_dir were in the last frame's picture: they move with the weather's drift
vec2 td_sky_before(vec3 world_dir, vec3 eye, float reach) {
    vec3 drift;
    if (td_replaces_clouds()) {
        // each layer drifts with its own wind: the one the ray meets at this distance
        float hy = cameraPosition.y + world_dir.y * reach;
        float mid_y = td_y(td_mid_base_m()), high_y = td_y(td_high_m());
        float mpb = td_mpb();
        float wm = smoothstep(mid_y - 50.0 / mpb, mid_y + 50.0 / mpb, hy);
        float wh = smoothstep(high_y - 200.0 / mpb, high_y, hy);
        // (what they did move, not their speed times the length of the frame: in a frame of seconds the
        // game makes up only some of the time, and the old picture was pushed past the clouds into rays)
        vec2 went = mix(mix(uCloudDriftStep, uCloudDriftStepMH.xy, wm), uCloudDriftStepMH.zw, wh);
        drift = vec3(went.x, 0.0, went.y);
    } else {
        // Photon's own clouds, with the storms in front: its cumulus wind
        const float angle = CLOUDS_CUMULUS_WIND_ANGLE * degree;
        drift = -CLOUDS_CUMULUS_WIND_SPEED * rcp(CLOUDS_SCALE) * float(daylight_cycle_enabled)
            * vec3(cos(angle), 0.0, sin(angle)) * frameTime;
    }
    return reproject_scene_space(world_dir * reach + eye - drift, false, false).xy;
}

void td_upscale_clouds(
    vec2 uv,
    ivec2 dst_texel,
    ivec2 src_texel,
    bool is_hand,
    out vec4 clouds_history,
    out vec3 clouds_data
) {
    const int upscaling = CLOUDS_TEMPORAL_UPSCALING;
    const int checkerboard_area = upscaling * upscaling;
    ivec2 offset_now = clouds_checkerboard_offsets[frameCounter % checkerboard_area];
    ivec2 max_src = ivec2(vec2(textureSize(colortex9, 0).xy) * taau_render_scale - 1.0);

    // (the last pixels of a picture whose size is not a multiple of four are in no block, and never drawn: each is done as the
    // one beside it, or filled from what this frame drew if that is of the other kind, sky or ground)
    ivec2 last = min(dst_texel, (max_src + 1) * upscaling - 1);
    bool beyond = last != dst_texel;
    if (beyond && (td_pixel_distance(last) < 0.0) == (td_pixel_distance(dst_texel) < 0.0)) {
        uv += vec2(last - dst_texel) / (view_res * taau_render_scale);
        dst_texel = last;
        beyond = false;
    }
    vec4 own = texelFetch(colortex9, src_texel, 0);
    vec2 own_data = texelFetch(colortex10, src_texel, 0).xy;

    if (is_hand) {
        // Tagged as terrain right at the camera, not as sky: a sky pixel the hand uncovers (or
        // that the turning sky moves onto a former hand pixel) then starts afresh instead of
        // taking the hand's samples as cloud history, which left a trail of the hand in the sky.
        clouds_history = vec4(0.0, 0.0, 0.0, 1.0);
        clouds_data = vec3(0.0, td_encode_terrain(0.0), 0.0);
        return;
    }

    float dist = td_pixel_distance(dst_texel);
    bool sky = dist < 0.0;
    // the block's sample this frame was drawn for this very pixel
    bool fresh = src_texel * upscaling + offset_now == dst_texel;

    // What this frame drew around this pixel for the same kind of pixel (sky, or terrain at
    // about this distance), and the range it spans
    vec4 sum = vec4(0.0);
    vec2 sum_data = vec2(0.0);
    float sum_w = 0.0;
    float sum_d = 0.0, sum_dw = 0.0, nearest = td_no_cloud;     // (the clouds' distances, weighted by how much cloud)
    vec4 close = vec4(0.0);             // (the same, of what lies within two or three pixels alone)
    float close_w = 0.0;
    vec4 closest = vec4(0.0);           // (and within one or two)
    float closest_w = 0.0;
    vec4 beside = own;
    float beside_d2 = 1e9;              // (the drawn sample next to this pixel, and how far off squared)
    vec4 lo = vec4(1e9), hi = vec4(-1e9);
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            ivec2 t = clamp(src_texel + ivec2(x, y), ivec2(0), max_src);
            ivec2 s = t * upscaling + offset_now;
            float sd = s == dst_texel ? dist : td_pixel_distance(s);
            float match = sky ? float(sd < 0.0) : td_terrain_match(sd, dist);
            if (match < 0.01) {
                continue;
            }
            vec4 v = texelFetch(colortex9, t, 0);
            vec2 vd = texelFetch(colortex10, t, 0).xy;
            float cd = td_cloud_distance(vd.x, v.a);
            if (!sky) {
                v = td_to_distance(v, sd, dist);
                vd.x *= (dist + 1.0) / (sd + 1.0);
            }
            vec2 o = vec2(s - dst_texel);
            float w = match / (1.0 + dot(o, o) / float(checkerboard_area));
            sum += w * v;
            sum_data += w * vd;
            sum_w += w;
            float c = match * exp(-dot(o, o) / 4.5);
            close += c * v;
            close_w += c;
            closest += c * c * v;
            closest_w += c * c;
            if (match > 0.5 && dot(o, o) < beside_d2) {
                beside_d2 = dot(o, o);
                beside = v;
            }
            if (cd < (sky ? td_no_cloud : td_cloud_share * sd)) {
                sum_d += w * (1.0 - v.a) * cd;
                sum_dw += w * (1.0 - v.a);
                nearest = min(nearest, cd);
            }
            if (match > 0.25) {
                lo = min(lo, v);
                hi = max(hi, v);
            }
        }
    }
    bool have_box = hi.a >= lo.a;
    vec4 spatial = sum_w > 0.0 ? sum / sum_w : (sky ? own : vec4(0.0, 0.0, 0.0, 1.0));
    vec2 spatial_data = sum_w > 0.0 ? sum_data / sum_w : (sky ? own_data : vec2(1e6, 0.0));

    // Where this pixel was in the last frame: terrain stays where it is, the sky's clouds move
    // with the weather's drift at the distance they are at
    vec3 view_dir = screen_to_view_space(vec3(uv, 1.0), false, false);
    vec3 eye = gbufferModelViewInverse[3].xyz;
    vec3 world_dir = normalize(view_to_scene_space(view_dir) - eye);
    vec2 screen = view_res * taau_render_scale;
    float reach = dist, parallax = 0.0;
    float cloud_dist = td_no_cloud;     // (the distance of the cloud this frame drew at this pixel)
    vec2 previous_uv;
    vec4 tags;                          // (what the four pixels round it were: colortex12.y)
    bool moved = false;
    float around_dist = sum_dw > 0.0 ? sum_d / sum_dw : td_no_cloud;    // (and round it)
    cloud_dist = fresh ? td_cloud_distance(own_data.x, own.a) : around_dist;
    bool over_terrain = false;          // (a cloud in front of terrain, which moves against it)
    if (sky) {
        // the open sky only turns with the head: it is as if at an infinite distance
        reach = 1e6;
        previous_uv = reproject_scene_space(world_dir * reach, false, false).xy;
        nearest = min(nearest, td_nearest_before(previous_uv * taau_render_scale, -1.0, tags));
        if (nearest < td_no_cloud) {
            vec2 turned_uv = previous_uv;
            reach = max(nearest, 4.0);
            previous_uv = td_sky_before(world_dir, eye, reach);
            moved = true;
            // (how many pixels this frame moved a cloud there against the open sky)
            parallax = length((previous_uv - turned_uv) * screen);
            // a cloud farther off beside a near one: at its own distance, if the last frame showed it there
            if (cloud_dist < td_no_cloud && parallax * (1.0 - reach / cloud_dist) > 0.5) {
                vec2 own_uv = td_sky_before(world_dir, eye, cloud_dist);
                float before = texelFetch(colortex12, ivec2(own_uv * screen), 0).x;
                if (clamp01(own_uv) == own_uv && before > 0.0
                    && parallax * reach * abs(1.0 / before - 1.0 / cloud_dist) < 0.5) {
                    previous_uv = own_uv;
                    parallax *= reach / cloud_dist;
                    reach = cloud_dist;
                }
            }
        }
    } else {
        previous_uv = reproject_scene_space(world_dir * reach + eye, false, false).xy;
        // Terrain farther off, with a cloud well in front of it (seen from above, or a hanging one before a mountain):
        // the old picture is carried along with the cloud, if the same terrain was behind it there
        if (dist > 64.0) {
            nearest = min(nearest, td_nearest_before(previous_uv * taau_render_scale, dist, tags));
            if (nearest < td_cloud_share * dist) {
                vec2 cloud_uv = td_sky_before(world_dir, eye, max(nearest, 4.0));
                float tag = texelFetch(colortex12, ivec2(cloud_uv * screen), 0).y;
                over_terrain = clamp01(cloud_uv) == cloud_uv && tag >= td_terrain_tag - 0.5
                    && td_terrain_match(td_decode_terrain(tag), dist) > 0.5;
                if (over_terrain) {
                    parallax = length((cloud_uv - previous_uv) * screen);
                    previous_uv = cloud_uv;
                    moved = true;
                    reach = max(nearest, 4.0);
                }
            }
        }
    }

    ivec2 history_texel = ivec2(previous_uv * screen);
    vec3 history_data = texelFetch(colortex12, history_texel, 0).xyz;
    // (the sky's history smoothly filtered, but not next to terrain, whose pixels hold only what
    // lies in front of it: there the nearest pixel)
    if (moved) {
        tags = textureGather(colortex12, previous_uv * taau_render_scale, 1);
    }
    bool smooth_history = sky ? max_of(tags) < td_terrain_tag - 0.5
                              : over_terrain && min_of(tags) >= td_terrain_tag - 0.5
                                    && td_terrain_match(td_decode_terrain(min_of(tags)), dist) > 0.5
                                    && td_terrain_match(td_decode_terrain(max_of(tags)), dist) > 0.5;
    vec4 history = smooth_history
        ? max0(catmull_rom_filter_fast(colortex11, previous_uv * taau_render_scale, 0.5))
        : texelFetch(colortex11, history_texel, 0);

    bool was_terrain = history_data.y >= td_terrain_tag - 0.5;
    // (between the outermost pixels' middles and the picture's edge the old picture holds only the edge's own colour: taken for
    // good there, a slow turn drew the edge out into the picture as streaks, which stood on after the turn. The edge is that of
    // the last block of four: what is past it is a copy)
    vec2 drawn = min(screen, vec2((max_src + 1) * upscaling));
    vec2 outside = max(0.5 - previous_uv * screen, previous_uv * screen - drawn + 0.5);
    float beyond_edge = max(max(outside.x, outside.y), 0.0);
    // (what was behind the old view has no place in its picture, though the sums give one: the clouds stood there upside down
    // after a leap that turned the view, or a change to the view from in front)
    bool behind = (mat3(gbufferPreviousModelView) * world_dir).z > -0.01;
    bool disocclusion = beyond_edge > 0.25 || behind
        || any(isnan(history))
        || world_age_changed
        || td_new_sky()
        || beyond
        || was_terrain != !sky;
    if (!disocclusion) {
        if (sky || over_terrain) {
            // a nearer cloud was there, which has moved on since
            float before = history_data.x;
            disocclusion = before > 0.0 && before < td_no_cloud
                && parallax * reach * (1.0 / before - 1.0 / reach) > 0.75;
        } else {
            // a different surface was there (an edge moved across this pixel)
            disocclusion = td_terrain_match(td_decode_terrain(history_data.y), dist) < 0.5;
        }
    }

    // How much the old picture is held within what this frame shows: the more, the faster the clouds
    // move past (after a frame of seconds, or a leap of the weather: all of it)
    float velocity_factor = smoothstep(0.15, 2.0, parallax);

    // As the clouds move past, a sample that contradicts the old picture replaces it: an edge that has come or gone, or
    // another cloud than the one there before (a tip in front of a far veil left its white with the veil, and was drawn out)
    float contradiction = 0.0;
    if (fresh && !disocclusion && (sky || over_terrain)) {
        float before = history_data.x > 0.0 ? min(history_data.x, td_no_cloud) : td_no_cloud;
        contradiction = max(smoothstep(0.1, 0.5, parallax) * smoothstep(0.15, 0.5, abs(own.a - history.a)),
            smoothstep(0.1, 0.4, parallax * reach * abs(1.0 / before - 1.0 / cloud_dist)));
    }

    // At some speeds parts of a moving cloud are never at the pixel that is drawn (at one pixel a frame a quarter of them):
    // the pixels right beside a drawn one take a share of it too
    if (!fresh && !disocclusion && (sky || over_terrain) && beside_d2 < 2.5) {
        history = mix(history, beside, (beside_d2 < 1.5 ? 0.3 : 0.12) * smoothstep(0.2, 1.0, parallax));
    }

    if (!sky) {
        // Terrain: what this frame drew for this pixel (or near it), the history held within what
        // this frame shows for terrain at this distance
        vec4 current = fresh ? own : spatial;
        vec2 current_data = fresh ? own_data : spatial_data;
        if (disocclusion) {
            history = current;
            history_data = vec3(td_no_cloud, 0.0, current_data.y);
        } else if (over_terrain) {
            if (velocity_factor > 0.05 && have_box) {
                history = mix(history, clamp(history, lo, hi), velocity_factor);
            }
        } else if (have_box) {
            vec4 margin = 0.1 * (hi - lo) + vec4(vec3(1e-3), 0.02);
            history = clamp(history, lo - margin, hi + margin);
        }
        float history_weight = disocclusion ? 0.0 : (fresh ? 0.75 : 1.0);
        history_weight *= 1.0 - contradiction;
        clouds_history = max0(mix(current, history, history_weight));
        // (Photon lays the clouds over terrain farther away than this: always, for what lies
        // in front of the terrain is all this pixel holds)
        clouds_data.x = min(td_kept_distance(clouds_history.a, fresh || disocclusion ? cloud_dist : td_no_cloud, history_data.x, around_dist), 0.9 * dist);
        clouds_data.y = td_encode_terrain(dist);
        clouds_data.z = mix(current_data.y, history_data.z, history_weight);
        return;
    }

    // Between a jump and the new place's weather the old clouds go over into the plain sky, in a few frames and not in one
    if (td_awaits_weather() && !world_age_changed) {
        vec2 turned = reproject_scene_space(world_dir * 1e6, false, false).xy;
        ivec2 t = ivec2(turned * screen);
        vec4 old = texelFetch(colortex11, t, 0);
        if (!behind && clamp01(turned) == turned && !any(isnan(old)) && texelFetch(colortex12, t, 0).y < td_terrain_tag - 0.5) {
            clouds_history = mix(max0(old), vec4(0.0, 0.0, 0.0, 1.0), 0.35);
            clouds_data = vec3(td_no_cloud, 1.0, own_data.y);
            return;
        }
    }

    // The sky, as Photon does it, with the weather's drift and only the sky's samples
    float ambient_scattering = own_data.y;
    vec4 current = own;
    if (disocclusion) {
        if (!fresh) {
            current = (0.25 * spatial + close) / (0.25 + close_w);
            ambient_scattering = spatial_data.y;
        }
        history = current;
        history_data = vec3(td_no_cloud, 0.0, ambient_scattering);
    } else if (velocity_factor > 0.05 && have_box) {
        history = mix(history, clamp(history, lo, hi), velocity_factor);
    }
    // (a pixel's age counts frames until each has had its first turn, and from there on the samples it is the mean of, each with
    // the same share: 16 with one, 17 with two and so on up to eight. Counted in frames, the second sample took the place of the
    // first and the next had an eighth each: for two seconds after every new sky, and where the view had turned, the grain of a
    // single sample stood on the clouds, white dots round every tuft)
    float turn = float(checkerboard_area);
    float pixel_age = disocclusion ? 0.0 : max0(history_data.y);
    // Through its first sixteen frames a pixel is the mean of all that was drawn within two or three pixels of it, later within
    // one or two, and that mean still counts as one and a half samples when its own come: a new sky is soft for a moment and grows sharp.
    // Filled once and left so
    // until its own turn, it was a comb of drawn and filled pixels, and then the grain of single samples.
    bool young = pixel_age < turn;
    bool own_seen = young && fract(pixel_age) < 0.25;       // (an age ending in a half: its own turn has not come yet)
    bool wide = pixel_age < 6.0;
    float mean_of = (wide ? 0.25 + 0.88 * pixel_age : 0.44 * pixel_age - 1.6) + (own_seen ? 0.5 : 0.0);
    float mean_w = wide ? close_w : closest_w;
    if (young && !fresh && !disocclusion && mean_w > 1e-4) {
        history = mix(history, (wide ? close : closest) / mean_w, mean_w / (mean_w + mean_of));
    }
    if (beyond_edge > 0.0 && !disocclusion && close_w > 0.0) {
        history = mix(history, close / close_w, 4.0 * beyond_edge);
    }
    if (!fresh && !disocclusion) {
        current = history;
        ambient_scattering = history_data.z;
    }

    float history_weight = disocclusion ? 0.0 : young ? 1.0 - rcp(min(mean_of, 1.5) + 1.0) : 1.0 - rcp(pixel_age - turn + 2.0);

    history_weight *= 1.0 - contradiction;

#ifndef TAAU
    // (Photon lets go of a history that falls between pixels, which clouds drifting past always do: only
    // about two frames' samples were left of a cloud, and all the grain of its dither showed. A little of it
    // is enough to keep the picture from softening.)
    vec2 pixel_center_offset = 1.0 - abs(fract(previous_uv * view_res) * 2.0 - 1.0);
    float offcenter_rejection = sqrt(pixel_center_offset.x * pixel_center_offset.y);
    history_weight *= mix(1.0, offcenter_rejection, 0.25 * history_weight);
#endif

    clouds_history = max0(mix(current, history, history_weight));
    clouds_data.x = td_kept_distance(clouds_history.a, fresh || disocclusion ? cloud_dist : td_no_cloud, history_data.x, around_dist);
    // A pixel only filled from others so far (its age ends in a half) grows no older than its first turn, whose sample is a third
    // of it then: as the view turns or the clouds move past, many are not drawn within sixteen frames, and kept a blur or a mesh
    // of drawn and filled ones for seconds.
    if (!fresh && young && (disocclusion || !own_seen)) {
        clouds_data.y = min(floor(pixel_age) + 1.5, turn - 0.5);
        clouds_data.z = mix(ambient_scattering, history_data.z, history_weight);
        return;
    }
    // (fewer as the clouds move past, and from the start again where another came)
    float grown = young ? floor(pixel_age) + 1.0 : fresh ? mix(pixel_age, turn - 1.0, contradiction) + 1.0 : pixel_age;
    if (young && grown >= turn) {
        grown = turn + 1.0;
    }
    clouds_data.y = min(grown, turn + mix(6.0, 0.0, smoothstep(0.05, 0.6, parallax)));
    clouds_data.z = mix(ambient_scattering, history_data.z, history_weight);
}
