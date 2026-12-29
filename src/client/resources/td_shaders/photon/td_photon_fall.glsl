/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Falling water: the upright sides of a river's water where its surface drops, by one block or by many.

    The texture of the rivers says for each column by a fall how high the lip lies (RiverSurface.lips). So each point knows how
    far its water has fallen, h, and for how long: tau = ((v0^2 + 2 g h)^(1/2) - v0) / g, v0 its speed over the lip. What the
    water carried over the lip at one moment stays together on its way down: a pattern of the place along the lip and of
    the time (clock - tau) moves with the speed of a free fall and is drawn out as the water gets faster, all of itself.
    At the lip the sheet is still whole and clear, with threads of white; air breaks in and closes it further down, but
    for gaps that fall with it (jets of water roughen and break up in air: Ervine and Falvey 1987).
    The pattern lies in space, not on the block's sides, so that it runs on round their corners; and those corners are not seen
    either: the sheet that is drawn is a smooth one, which runs through the blocks of the curtain (td_fall_hidden).
    Where the drop is one block only, nothing hangs: the river's own surface bends down before the edge (td_slides).
*/
#if !defined TD_PHOTON_FALL_INCLUDED
#define TD_PHOTON_FALL_INCLUDED

#include "/include/td/td_photon_river.glsl"

const float TD_FALL_G = 9.81;   // blocks/s^2: a fall is as long as it looks

struct TdFall {
    bool on;
    float lip, foot;   // y of the surfaces it falls from and to
    float speed;       // blocks/s over the lip
};

// What the rivers' texture says of the column at scene_xz: height of a fall's lip and foot, speed over it, height of the water + 1; 0: nothing.
vec4 td_fall_texel(vec2 scene_xz) {
    vec2 q = cameraPositionFract.xz + scene_xz - uRiverBox.xy;
    if (uRiverBox.z <= 0.0 || min(q.x, q.y) < 0.0 || max(q.x, q.y) >= uRiverBox.z) return vec4(0.0);
    return texelFetch(uRiverWakeTex, ivec2(q) + ivec2(0, 1280), 0);
}

// The fall that the water in such a column belongs to; y: the height looked at.
TdFall td_fall_of(vec4 t, float y) {
    TdFall f = TdFall(false, 0.0, 0.0, 0.0);
    if (t.w < 0.5 || t.z <= 0.0) return f;   // (no river; no fall by it)
    // (the blocks' heights are given less a multiple of 1024; water stands 8/9 high in its block)
    f.lip = y + mod(t.x + 8.0 / 9.0 - y + 512.0, 1024.0) - 512.0;
    f.foot = f.lip - mod(t.x - t.y, 1024.0);
    f.speed = clamp(t.z, 0.8, 8.0);
    f.on = y < f.lip + 0.2 && y > f.foot - 1.5;
    return f;
}

TdFall td_fall_at(vec2 scene_xz, float y) { return td_fall_of(td_fall_texel(scene_xz), y); }

vec4 td_fall_own = vec4(0.0);   // that of the water's column at this pixel,
bool td_fall_looked = false;    // once td_fall_hidden has looked there

// The light on the side of falling water. The game takes a level of sky light away in every block of water, though the
// curtain hangs in the open air: only its topmost block kept all of it, and as Photon's mirrored sky and its light fall off
// within the first levels, a line ran across every fall one block under its lip.
vec2 td_fall_light(vec2 light, vec3 scene, vec3 side) {
    if (light.y < 0.5 || abs(side.y) > 0.5) return light;
    TdFall f = td_fall_of(td_fall_looked ? td_fall_own : td_fall_texel(scene.xz - 0.5 * side.xz), float(cameraPositionInt.y) + cameraPositionFract.y + scene.y);
    return f.on ? vec2(light.x, min(light.y + 2.0 / 15.0, 1.0)) : light;
}

// How much of the direct light comes to the sheet as it turns away from it: all up to 60 degrees, none from a quarter turn on.
float td_fall_turned(vec3 side, vec3 light) {
    return smoothstep(0.0, 0.5, dot(side.xz, light.xz) / max(length(light.xz), 1e-3));
}

// The height up to which such a column holds water, its own or a fall's; y: a height near it. Far below: none.
float td_fall_top(vec4 t, float y) {
    return t.w < 0.5 ? -1e6 : y + mod(t.w - 1.0 + 8.0 / 9.0 - y + 512.0, 1024.0) - 512.0;
}

/*
    The sheet: where the blocks of water beside a fall stand higher than its foot, smoothed over a block and a half each way
    (a quadratic B-spline), is 1/2. On a straight lip that is the side of the blocks itself (a little before it, TD_FALL_EDGE);
    a corner that stands out is cut round, one that goes in is filled. Banks have no say: the sheet runs straight into them.
    y: a height above the fall's foot.
*/
const float TD_FALL_EDGE = 0.47;

// (The columns round the last place asked for, 4 x 4 of them: the way along a line of sight stays among them.)
ivec2 td_sheet_from = ivec2(-1000000);
float td_sheet_y = -1e6;
mat4 td_sheet_river, td_sheet_water;   // 1 where a river's column is, and where its water stands above y; [z][x]

// f: where between them the place is; on: whether it is the second three of the four that count.
void td_sheet_columns(vec2 scene_xz, float y, out vec2 f, out bvec2 on) {
    vec2 q = cameraPositionFract.xz + scene_xz - uRiverBox.xy, i = floor(q);
    ivec2 c = ivec2(i) - 1;
    f = q - i - 0.5;
    if (y != td_sheet_y || any(lessThan(c, td_sheet_from)) || any(greaterThan(c, td_sheet_from + 1))) {
        td_sheet_y = y;
        td_sheet_from = clamp(c - ivec2(lessThan(f, vec2(0.0))), ivec2(0), ivec2(int(uRiverBox.z) - 4));
        mat4 w;
        for (int b = 0; b < 4; b += 2) {
            vec2 at = (vec2(td_sheet_from) + vec2(1.0, float(b) + 1281.0)) * TD_WAKE_TEXEL;
            vec4 l = textureGather(uRiverWakeTex, at, 3), r = textureGather(uRiverWakeTex, at + vec2(2.0 * TD_WAKE_TEXEL.x, 0.0), 3);
            w[b] = vec4(l.wz, r.wz);
            w[b + 1] = vec4(l.xy, r.xy);
        }
        for (int b = 0; b < 4; b++) {
            td_sheet_river[b] = step(0.5, w[b]);
            td_sheet_water[b] = td_sheet_river[b] * step(512.0, mod(w[b] - 1.0 + 8.0 / 9.0 - y + 512.0, 1024.0));
        }
    }
    on = greaterThan(c, td_sheet_from);
}

vec4 td_sheet_weights(float f, bool on) {
    vec3 w = vec3(0.5 * (0.5 - f) * (0.5 - f), 0.75 - f * f, 0.5 * (0.5 + f) * (0.5 + f));
    return on ? vec4(0.0, w) : vec4(w, 0.0);
}

vec4 td_sheet_slopes(float f, bool on) { return on ? vec4(0.0, f - 0.5, -2.0 * f, f + 0.5) : vec4(f - 0.5, -2.0 * f, f + 0.5, 0.0); }

float td_fall_sheet(vec2 scene_xz, float y) {
    vec2 f;
    bvec2 on;
    td_sheet_columns(scene_xz, y, f, on);
    vec4 kx = td_sheet_weights(f.x, on.x), kz = td_sheet_weights(f.y, on.y);
    return dot(td_sheet_water * kz, kx) / (1e-4 + dot(td_sheet_river * kz, kx));
}

// Its slope, towards the water; sheet: the same as above.
vec2 td_fall_slope(vec2 scene_xz, float y, out float sheet) {
    vec2 f;
    bvec2 on;
    td_sheet_columns(scene_xz, y, f, on);
    vec4 kx = td_sheet_weights(f.x, on.x), kz = td_sheet_weights(f.y, on.y), ex = td_sheet_slopes(f.x, on.x), ez = td_sheet_slopes(f.y, on.y);
    vec4 a = td_sheet_river * kz, h = td_sheet_water * kz;
    vec3 all = vec3(1e-4 + dot(a, kx), dot(a, ex), dot(td_sheet_river * ez, kx)), water = vec3(dot(h, kx), dot(h, ex), dot(td_sheet_water * ez, kx));
    sheet = water.x / all.x;
    return (water.yz * all.x - water.x * all.yz) / (all.x * all.x);
}

// Does the river stand as high as a fall's lip in one of the four columns beside this one?
bool td_fall_beside(vec2 scene_xz, float lip) {
    float near = 1.0;
    for (int i = 0; i < 4; i++) near = min(near, abs(td_fall_top(td_fall_texel(scene_xz + (i < 2 ? vec2(2 * i - 1, 0) : vec2(0, 2 * i - 5))), lip) - lip));
    return near < 0.05;
}

bool td_fall_found = false;           // this pixel shows a fall's sheet:
bool td_fall_level = false;           // or not that, but the river's level surface, where the blocks have none (then the way to it:)
TdFall td_fall_here;                  // which fall's,
vec3 td_fall_scene = vec3(0.0);       // where (from the camera),
vec3 td_fall_side = vec3(0.0);        // and which way it faces there (level)
float td_fall_from = 1.5;             // (the river's surface:) how far its lip is, blocks, up to one and a half
float td_fall_lip = 0.0;              // and how much of its bed there is out of sight, 0..1

// Blocks from a straight lip, from what td_fall_sheet says there.
float td_fall_blocks(float sheet) {
    return sheet > 5.0 / 6.0 ? 1.5 - pow(max(6.0 * (1.0 - sheet), 0.0), 1.0 / 3.0) : max(1.5 * (sheet - 0.5), 0.0);
}

float td_fall_brink(float blocks) { return 1.0 - smoothstep(0.65, 1.5, blocks); }

/*
    Down a step of one block the river slides, as over a ledge of its bed: its surface bends down before the edge, smooth and
    dark, and dives with white water into what stands below. It has the length of a free fall of that height (0.45 s at the
    river's speed), at most the block before the edge: there every line of sight to it comes through a side of the blocks.
*/
float td_fall_slid = -1.0;   // (of td_fall_level:) how far down that slide it is, 0 at its beginning, 1 at the edge
float td_fall_way = 1e6;     // how far it is from this side of the blocks to what stands behind the water (set where it is called from)

bool td_slides(TdFall f) { return f.speed > 0.0 && f.lip - f.foot < 1.5; }

float td_slide_reach(TdFall f) { return clamp(0.45 * f.speed, 0.7, 1.0); }

// Blocks from the edge, upstream; beyond it less than none (only near it).
float td_slide_before(float sheet) {
    float v = (sheet - 0.5) * 4.0 / 3.0;
    return sheet > 5.0 / 6.0 ? td_fall_blocks(sheet) : v + 0.634 * v * v * v;
}

const float TD_SLIDE_EDGE = 4.0 / 3.0 * (0.5 - TD_FALL_EDGE);

float td_slide_gone(TdFall f, float sheet) {
    float reach = td_slide_reach(f);
    return clamp((reach - td_slide_before(sheet)) / (reach + TD_SLIDE_EDGE), 0.0, 1.0);
}

// The height of its surface.
float td_slide_y(TdFall f, float sheet) {
    float gone = td_slide_gone(f, sheet);
    return f.lip - (f.lip - f.foot) * gone * gone * (2.2 - 1.2 * gone);
}

// Where the sight comes to the pool of a fall, past its sheet; runs: blocks of water may hang over it there, far: it is a long
// way to it. True: it shows itself there.
bool td_fall_pool(TdFall f, vec3 scene, float y, bool runs, bool far) {
    td_fall_lip = 0.0;
    td_fall_scene = scene * (1.0 + (f.foot - y) / scene.y);
    // (under the blocks of the curtain the pool has no surface of its own, beside them it has; there it rises to the
    // floor of these blocks, a ninth, and who comes out from under them lower than that is under it already)
    vec2 low = scene.xz * (1.0 + max(f.foot + 0.11 - y, scene.y) / scene.y);
    td_fall_level = !far && (abs(td_fall_top(td_fall_texel(td_fall_scene.xz), f.foot) - f.foot) > 0.05 || abs(td_fall_top(td_fall_texel(low), f.foot) - f.foot) > 0.05)
            || runs && (td_fall_beside(td_fall_scene.xz, f.lip) || td_fall_beside(low, f.lip));
    return !td_fall_level;
}

// How far inside of a fall's water a place is, more than 0 in it: across a sheet that hangs, down from the surface of a slide.
float td_fall_in(TdFall f, bool slides, float sheet, float y) {
    return !slides ? sheet - TD_FALL_EDGE : sheet < TD_FALL_EDGE ? min(f.foot - y, -0.02) : td_slide_y(f, sheet) - y;
}

/*
    Looks for the sheet along the line of sight through a side of the falling water's blocks, or through the river's surface.
    True: there is nothing here to be seen. The sight goes past the sheet, where a corner of the blocks stands out; or it came
    down through the river's surface: from there the river runs over the lip and out of sight, but the game draws the side all
    the same, and with it the blocks of the fall, and of the next step beside it, stood in the lip like boxes of glass.
*/
bool td_fall_hidden(vec3 scene, vec3 side, bool in_air) {
    td_fall_found = td_fall_level = false;
    td_fall_lip = 0.0;
    td_fall_from = 1.5;
    td_fall_slid = -1.0;
    td_fall_side = vec3(0.0, 1.0, 0.0);
    if (uRiverBox.z <= 0.0) return false;
    float eye = float(cameraPositionInt.y) + cameraPositionFract.y, y = eye + scene.y, level = length(scene.xz);
    bool up = side.y > 0.5, below = side.y < -0.5, upright = !up && !below;
    vec4 own = td_fall_texel(up ? scene.xz : scene.xz - 0.5 * side.xz);
    td_fall_own = own;
    td_fall_looked = true;
    TdFall f = td_fall_of(own, y);
    bool slides = td_slides(f);
    // (from below: the river's surface where the sheet does not reach, in a corner of the blocks that stands out)
    if (below && !slides) return in_air && f.on && y > f.lip - 0.4 && td_fall_sheet(scene.xz, f.foot + 0.5) < TD_FALL_EDGE;
    if (up) {
        // (what the sight comes to a block and more further down counts too: there the river's bed ends, in blocks)
        vec2 down = scene.xz * min(1.6 / max(-scene.y, 1e-3), 3.0 / max(level, 1e-3));
        TdFall ahead = td_fall_at(scene.xz + down, y);
        if (ahead.on && y > ahead.lip - 0.4) {
            float past = td_fall_sheet(scene.xz + down, ahead.foot + 0.5);
            td_fall_lip = td_slides(ahead) ? 1.0 - smoothstep(TD_FALL_EDGE - 0.1, 0.8, past) : td_fall_brink(td_fall_blocks(past));
        }
    } else if (upright) {
        float a = td_fall_top(own, y);
        bool here = y < a + 0.02;
        if (!here || eye > a) {
            float b = td_fall_top(td_fall_texel(scene.xz + 0.5 * side.xz), y);
            bool there = y < b + 0.02;   // (water on one side of it, none on the other)
            if (here != there && eye > (here ? a : b) && dot(scene.xz, side.xz) * (here ? 1.0 : -1.0) > 0.0) return true;
        }
    }
    // (from below the sides reach higher than the lip, td_fall_corner)
    bool raised = upright && f.speed > 0.0 && y > f.lip && y < f.lip + 3.2;
    if (upright && f.speed <= 0.0) {
        // (the far side of a fall, by the bank)
        TdFall past = td_fall_of(td_fall_texel(scene.xz + 0.5 * side.xz), y);
        if (past.speed > 0.0 && y > past.lip && y < past.lip + 3.2) return true;
    }
    if (!f.on && !raised || level < 0.3) return false;
    float over = f.foot + 0.5, step = 0.25 / level, t = 0.0;
    // (the pool: in a corner that the sheet fills it lies behind it, and would end in the corners of the blocks)
    bool pool = up && y < f.lip - 0.4;
    if (pool && (scene.y > -0.05 || abs(y - f.foot) > 0.3) || below && y < f.lip - 0.4) return false;
    // (over a step of one block the game lets water run out for a block, which the map does not know of: the sheet hangs behind it)
    bool runs = y > td_fall_top(own, y) + 0.05 && y < f.lip + 0.02;
    // (from under water: the sight comes out of a slide before it reaches this side)
    bool under = slides && !in_air && (below || upright && eye < f.lip);
    if (slides && upright && !under) {
        if (y > f.lip + 0.02) return true;
        if (runs) {
            // (out of a block that ran out)
            bool in_it = td_fall_beside(scene.xz - 0.5 * side.xz, f.lip), past = td_fall_beside(scene.xz + 0.5 * side.xz, f.lip);
            if (in_it != past && dot(scene.xz, side.xz) * (in_it ? 1.0 : -1.0) > 0.0) return true;
        }
    }
    // (so far over the lip that not even the nearest place looked at below lies under it)
    if (upright && !slides && eye < f.lip && scene.y * (1.0 - min(6.0 * step, 0.95)) > f.lip - eye) return true;
    if (upright && eye > f.lip + 0.02 && y < f.lip - 0.02) {
        // (where the sight comes down to the height of the lip: through the river's surface, or beside it)
        float k = (f.lip - eye) / scene.y;
        float s = td_fall_sheet(scene.xz * k, over);
        vec4 there = td_fall_texel(scene.xz * k);
        if ((slides || s >= TD_FALL_EDGE) && there.w > 0.5) {
            if (runs && !slides || abs(td_fall_top(there, f.lip) - f.lip) < 0.05) return true;
            if (!slides) {
                td_fall_lip = 1.0;   // (in a corner that the sheet fills the river has no surface of its own)
                td_fall_from = td_fall_blocks(s);
                td_fall_scene = scene * k;
                td_fall_level = true;
                return false;
            }
        }
    }
    float turn = under ? -1.0 : 1.0, sheet = td_fall_sheet(scene.xz, over), s = turn * td_fall_in(f, slides, sheet, y);
    if ((up && !pool || below) && (slides ? td_slide_gone(f, sheet) <= 0.0 : s >= 0.0)) {
        td_fall_from = slides ? td_slide_before(sheet) : td_fall_blocks(s + TD_FALL_EDGE);
        if (!slides) td_fall_lip = max(td_fall_lip, td_fall_brink(td_fall_from));
        return false;
    }
    if (below && !under) return true;
    // The sheet lies before this side: back to where the sight comes into it; but where no river is before it, by a bank
    // that ends lower down, the side is the sheet's own end. Or it lies behind: on to it.
    bool back = s >= 0.0, met = false, pooled = false;
    if (!back && (pool || under)) return false;
    bool end = back && !pool && !under && td_fall_texel(scene.xz + 0.5 * side.xz).w < 0.5;
    float len = length(scene), nears = max(level - scene.y, 0.1 * len);   // (as fast as it can come nearer to a slide)
    if (slides && back) step = 0.2 / len;
    for (int i = 0; i < (back ? 6 : slides ? 16 : runs ? 11 : 6) && !end && (!back || t > step - 0.95); i++) {
        float dt = back ? -step : slides ? max(-s, 0.03) / nears : step, y1 = y + scene.y * (t + dt);
        if (slides && !back && (y1 < f.foot || y1 > f.lip + 0.02)) break;
        float s1 = turn * td_fall_in(f, slides, td_fall_sheet(scene.xz * (1.0 + t + dt), over), y1);
        met = back ? s1 < 0.0 : s1 >= 0.0;
        t += met ? dt * s / (s - s1) : dt;
        pooled = !back && !slides && scene.y < -1e-3 && y + scene.y * t < f.foot;   // (it comes to the pool before)
        if (met || pooled) break;
        s = s1;
    }
    if (!back) {
        if (slides && !met) pooled = scene.y < -1e-3;
        if (pooled) {
            // (from above a block may have run out over the pool there, which has no surface then: better drawn twice than
            // not at all; what lies further on shows itself, but for what is under more of them)
            if (td_fall_pool(f, scene, y, runs || slides && up, slides && level * (y - f.foot) > -1.6 * scene.y)) return true;
            if (!slides || length(td_fall_scene) < len + td_fall_way) return false;
            // (where the river is one block deep, its bed ends a ninth above the pool, and the water runs over that)
            td_fall_scene = scene * (1.0 + max(td_fall_way - 0.03, 0.0) / len);
            return y + scene.y * td_fall_way / len > f.foot + 0.2;
        }
        if (!met) return true;
    }
    if (pool && (!met || scene.y * (1.0 + t) > f.lip - eye) || slides && !met && !end) return false;
    td_fall_scene = scene * (1.0 + t);
    if (eye < f.lip && td_fall_scene.y > f.lip - eye) return true;   // (over the lip and away)
    td_fall_scene.y = min(td_fall_scene.y, f.lip - eye);
    vec2 slope = end ? vec2(0.0) : td_fall_slope(td_fall_scene.xz, over, sheet);
    td_fall_here = f;
    if (slides && !end) {
        float gone = td_slide_gone(f, sheet);
        td_fall_from = td_slide_before(sheet);
        slope *= (sheet > 5.0 / 6.0 ? 2.0 * pow(max(6.0 * (1.0 - sheet), 1e-3), -2.0 / 3.0) : 1.0 / (0.75 - td_fall_from * td_fall_from))
                * (f.lip - f.foot) * gone * (4.4 - 3.6 * gone) / (td_slide_reach(f) + TD_SLIDE_EDGE);
        slope *= min(1.0, 2.0 / max(length(slope), 1e-3));
        if (pool && dot(slope, scene.xz) <= 0.0) return false;   // (nor the pool from behind the slide)
        td_fall_side = turn * normalize(vec3(-slope.x, 1.0, -slope.y));
        td_fall_slid = gone;
        td_fall_lip = under ? 0.0 : max(td_fall_lip, smoothstep(0.0, 0.45, gone));   // (stirred up: less and less is seen through it)
        td_fall_level = true;
        return false;
    }
    vec3 facing = dot(slope, slope) > 1e-4 ? -normalize(vec3(slope.x, 0.0, slope.y)) : side;
    if (abs(facing.y) > 0.5 || pool && dot(slope, scene.xz) <= 0.0) return false;   // (nor the pool from behind the fall)
    td_fall_side = facing;
    td_fall_lip = 0.0;
    td_fall_found = true;
    return false;
}

/*
    The corners of the blocks at a fall's lip, moved in the vertex stage; turned: the face's tangents and normal.
    The game lets flowing water stand the lower at a corner the more air there is round it, 0.17 to 0.86 of a block
    (FluidRenderer.calculateAverageHeight), so that the topmost blocks of a curtain are a row of points and notches. The sheet
    has its lip at one height all along: all of these corners are brought there, in every face that meets in one, so that no
    gap opens between them. For an eye below the lip the sides reach higher still, for in a corner that the sheet fills it hangs
    up to 0.8 blocks before them. What of them lies above the lip is cut away again (td_fall_hidden).
*/
const float TD_FALL_LOWEST = 0.80;    // how far below the lip a corner of its blocks may be (blocks): less than their floor, 8/9,
const float TD_FALL_HIGHEST = 0.05;   // and how far above it (the blocks of the next fall upstream end 1/9 above it)

void td_fall_corner(inout vec3 scene, inout mat3 turned) {
    if (uRiverBox.z <= 0.0) return;
    float eye = float(cameraPositionInt.y) + cameraPositionFract.y, y = eye + scene.y, lip = -1e6;
    ivec2 corner = ivec2(floor(cameraPositionFract.xz + scene.xz - uRiverBox.xy + 0.5));
    bool hangs = false;
    for (int i = 0; i < 4; i++) {   // (the columns that meet there)
        ivec2 q = corner - ivec2(i & 1, i >> 1);
        if (min(q.x, q.y) < 0 || max(q.x, q.y) >= int(uRiverBox.z)) continue;
        vec4 t = texelFetch(uRiverWakeTex, q + ivec2(0, 1280), 0);
        if (t.w < 0.5 || t.z <= 0.0) continue;
        float above = mod(t.x + 8.0 / 9.0 - y + 512.0, 1024.0) - 512.0;
        if (above > -TD_FALL_HIGHEST && above < TD_FALL_LOWEST) lip = max(lip, y + above);
        hangs = hangs || above > -0.5 && above < mod(t.x - t.y, 1024.0) + 1.5;
    }
    // (the game draws a block's sides a thousandth of a block inside of it: where two of them meet in a corner the light behind came through)
    vec2 whole = vec2(corner) + uRiverBox.xy - cameraPositionFract.xz;
    if (hangs && abs(turned[2].y) < 0.5 && distance(whole, scene.xz) < 0.01) scene.xz = whole;
    if (lip < -1e5) return;
    float up = abs(turned[2].y) < 0.5 && dot(scene, turned[2]) < 0.0 ? max(lip - eye, 0.0) : 0.0;
    scene.y = lip - eye + min(0.8 * up / max(length(scene.xz) - 0.8, 0.3), 3.0);
    if (abs(turned[2].y) > 0.5) turned = mat3(1.0, 0.0, 0.0, 0.0, 0.0, sign(turned[2].y), 0.0, sign(turned[2].y), 0.0);   // (level now)
}

// What td_foam_hash makes of its three products.
vec4 td_fall_hash(uvec4 h) {
    h = (h ^ (h >> 15u)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12u)) * 0x297a2d39u;
    h ^= h >> 15u;
    return vec4(h & 0xffffffu) * (1.0 / 16777215.0);
}

// Value noise of k cells a block across and m cells a second, x its value and yz its slope in x and z. The clock comes round
// after 819.2 s: m times that must be whole.
vec3 td_fall_noise(vec2 at, float time, int k, float m, uint salt) {
    vec2 q = (cameraPositionFract.xz + at) * float(k), i = floor(q), f = q - i;
    ivec2 c = cameraPositionInt.xz * k + ivec2(i);
    float s = time * m, j = floor(s), g = s - j, turn = 819.2 * m;
    // (td_foam_hash of the cell's four corners, now and next: it multiplies x, y and the salt each by a number of its own,
    // and one more of x is one more of that number)
    const uvec3 by = uvec3(0x8da6b343u, 0xd8163841u, 0xcb1ab31fu);
    uvec2 x = uint(c.x) * by.x + uvec2(0u, by.x), z = uint(c.y) * by.y + uvec2(0u, by.y);
    uvec4 h = x.xyxy ^ z.xxyy;
    vec4 now = td_fall_hash(h ^ (salt + uint(mod(j, turn)) * 8u) * by.z), next = td_fall_hash(h ^ (salt + uint(mod(j + 1.0, turn)) * 8u) * by.z);
    vec2 u = f * f * (3.0 - 2.0 * f), du = 6.0 * f * (1.0 - f) * float(k);
    g = g * g * (3.0 - 2.0 * g);
    now = mix(now, next, g);
    float a = now.x, b = now.y, d = now.z, e = now.w;
    float n = a - b - d + e;
    return vec3(a + (b - a) * u.x + (d - a) * u.y + n * u.x * u.y, du * (vec2(b - a, d - a) + n * u.yx));
}

/*
    The white of the water that left the lip at this place, late seconds ago (negative: it has still so long to go): how much
    of it covers the water here (0..1) for a mean of cover, light its brightness, relief its slope in x and z, part a second pattern (0..1).
*/
float td_fall_white(vec2 at, float late, float cover, float footprint, out float light, out vec2 relief, out float part) {
    float time = uRiverBox.w * 3.2 - late;
    float near = 1.0 - smoothstep(0.03, 0.14, footprint), mid = 1.0 - smoothstep(0.10, 0.45, footprint);
    // threads that run together and part again
    vec2 sway = td_fall_noise(at, time, 2, 2.5, 401u).yz;
    vec2 p = at + 0.035 * vec2(sway.y, -sway.x);
    const vec3 none = vec3(0.5, 0.0, 0.0);
    vec3 thread = td_fall_noise(p, time, 3, 1.25, 402u), lump = none, fine = none, spray = none;
    if (mid > 0.0) lump = mix(none, td_fall_noise(p, time, 6, 6.25, 403u), mid);
    if (near > 0.0) {
        fine = mix(none, td_fall_noise(p + 0.06 * (lump.x - 0.5), time + 0.02 * thread.x, 14, 12.5, 404u), near);
        spray = mix(none, td_fall_noise(p + 0.05 * (fine.x - 0.5), time + 0.03 * lump.x, 27, 25.0, 405u), near);
    }
    // (some of it comes down in broad veils, with wide gaps beside them: the river brings here more water and there less)
    float broad = smoothstep(0.28, 0.72, td_fall_noise(at, time, 1, 0.3125, 406u).x);
    cover *= 1.0 + 0.62 * (broad - 0.55) * (1.0 - smoothstep(0.90, 0.97, cover));
    vec3 sum = 0.36 * thread + 0.32 * lump + 0.20 * fine + 0.12 * spray;
    float f = smoothstep(0.24, 0.76, sum.x + 0.10 * (broad - 0.5)), soft = 0.12 + 0.38 * (1.0 - mid);
    float white = smoothstep(1.0 - cover - soft, 1.0 - cover + soft, f);
    // thick threads stand out and are bright, what lies between them is in their shade
    light = 0.30 + 0.66 * smoothstep(0.28, 0.76, 0.24 * thread.x + 0.32 * lump.x + 0.26 * fine.x + 0.18 * spray.x);
    part = smoothstep(0.25, 0.75, 0.3 * thread.x + 0.45 * lump.x + 0.25 * fine.x);
    relief = 0.18 * thread.yz + 0.11 * lump.yz + 0.040 * fine.yz + 0.012 * spray.yz;
    return mix(cover, white, 0.35 + 0.65 * mid);
}

#if defined PROGRAM_GBUFFERS_WATER && defined fsh
/*
    How much of what lies behind the sheet a gap between its threads hides (0..1). Right behind it stands the wet wall it falls
    down, seen through a film of water. Higher up, over the bed of the river it comes from, there is the river's own deep
    water: the lip is as dark and whole as that. The wall must not begin there with the hard line of its topmost block: the
    dark comes down in tongues (looked for in the picture a little further up). part: 0..1, how short they are.
*/
float td_fall_shut(float part) {
    float eye = -(gbufferModelView * vec4(td_fall_scene, 1.0)).z, level = length(td_fall_scene.xz);
    if (eye <= 0.05) return 1.0;
    float block = gbufferProjection[1][1] * 0.5 * view_res.y * taau_render_scale / eye, square = max(-dot(td_fall_scene, td_fall_side) / eye, 0.0), shut = 0.0;
    float dither = fract(52.9829189 * fract(dot(gl_FragCoord.xy + 5.588238 * float(frameCounter & 7), vec2(0.06711056, 0.00583715))));
    float reach = 1.6 * (0.35 + 0.65 * (1.0 - part));
    for (int i = 0; i < 5; i++) {
        float up = i == 0 ? 0.0 : 0.4 * (float(i) - dither);
        if (up >= reach || shut >= 1.0) break;
        int py = int(gl_FragCoord.y + up * block);
        if (float(py) >= view_res.y * taau_render_scale) break;
        float ndc = texelFetch(depthtex1, ivec2(int(gl_FragCoord.x), py), 0).x * 2.0 - 1.0;
        float z = -(gbufferProjectionInverse[2][2] * ndc + gbufferProjectionInverse[3][2]) / max(gbufferProjectionInverse[2][3] * ndc + gbufferProjectionInverse[3][3], 1e-6);
        // (blocks from the sheet to what stands behind, straight through it)
        shut = max(shut, smoothstep(1.5, 2.2, (z - eye) * square) * (1.0 - smoothstep(0.0, 0.35, up / 1.6 - (1.0 - part) * 0.65)));
    }
    if (shut <= 0.0) return 0.0;
    // (only where the river itself is behind: past a corner of the lip the sight goes on through the open air)
    return shut * smoothstep(0.70, 0.95, td_fall_sheet(td_fall_scene.xz * (1.0 + 1.6 / max(level, 0.5)), td_fall_here.foot + 0.5));
}
#endif

#endif // TD_PHOTON_FALL_INCLUDED
