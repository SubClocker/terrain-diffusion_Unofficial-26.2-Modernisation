/*
 * The mod's own distant land (client/far/FarView), drawn by the mod itself with this program (client/far/FarIris): a
 * grid of corners without vertex data, each reading its height from the ring's part of a texture. Only what every profile
 * of the language has may be used here: the text is compiled as it stands. With TD_FAR_SEA it is the water: a sheet through the
 * same corners, under the ground where there is none.
 *
 * With TD_FAR_LOOK 1 the same ground is drawn as blocks: flat tops, upright sides, one colour each. A patch is a square of
 * blocks of one size (client/far/FarBlocks), each block four corners at the height of its top; between two neighbours
 * stands a side from one top to the other. The sizes double with the distance from the eye: each block of the world has a
 * distance of its own, near that of the others, from which on it is drawn whole instead of in four, so there is no line where
 * the size changes, and nothing but that depends on the eye. A block that is not drawn itself lies deep under those that
 * are drawn in its place, so that the sides of its neighbours go down behind them.
 */
#include "/include/global.glsl"

const int TD_FAR_PATCH = 32;        // cells a side of the patch drawn again and again (FarRing.PATCH)
const int TD_FAR_RINGS = 7;         // (FarLand.RINGS)
const int TD_FAR_LOOK = 0;          // 0 smooth, 1 blocks: the mod puts it into the text it compiles (FarIris)
const float TD_FAR_DOWN = 20000.0;  // blocks: deeper than any land goes down

layout(location = 0) in ivec3 td_far_patch;   // the patch's column and row, its ring

out vec3 td_far_scene;
#ifndef TD_FAR_SEA
out vec3 td_far_normal;
out vec2 td_far_cell;
flat out int td_far_column;
flat out vec4 td_far_one;           // blocks: the colour, and what lies there; under 0: not to be drawn
flat out vec3 td_far_face;          // which way it looks, for the light
#endif

uniform mat4 gbufferModelView;
uniform mat4 uFarProjection;
uniform vec2 taa_offset;

uniform sampler2D uFarHeightTex;    // blocks over the sea: the ground, the water's surface; the rings side by side
uniform vec4 uFarRing[TD_FAR_RINGS];   // in cells of the innermost ring: a ring's first corner (x, z) from the corner before the eye, its cells' width; its first column in the textures
uniform vec3 uFarGrid;              // the innermost ring's cells: their width in blocks, the eye's place in its own (x, z)
uniform vec4 uFarFrame;             // the sea's height from the eye; cells a side; depth of the screen: z * this + w * that

uniform float uFarCurve;            // the real Earth's drop: at least this times the squared distance, whatever the setting

float td_far_height(ivec2 c, int column) {
#ifdef TD_FAR_SEA
    return texelFetch(uFarHeightTex, c + ivec2(column, 0), 0).y;
#else
    return texelFetch(uFarHeightTex, c + ivec2(column, 0), 0).x;
#endif
}

#ifndef TD_FAR_SEA
const int TD_FAR_BLOCKS = 32;       // blocks a side of a patch (FarBlocks.SIDE)
const float TD_FAR_FROM = 2.0;      // the land's own slope begins to count where blocks grow four wide, and counts for half where they are sixteen
const float TD_FAR_STEEP = 8.0;     // land that rises by one in so many or more goes up in steps as high as the blocks are wide

layout(location = 1) in ivec4 td_far_block;   // the patch's first block (x, z) from the one the eye is over, the blocks' size as a power of two, the first ring to look in

uniform ivec2 uFarOver;             // the block of the world the eye is over
uniform vec2 uFarIn;                // the eye's place in it
uniform ivec4 uFarCorner[TD_FAR_RINGS];       // a ring's first corner (x, z) from there, its cells' width, all in blocks; its first column in the textures
uniform uvec4 uFarShown[2 * TD_FAR_RINGS];    // which patches of a ring show ground, a bit each
uniform vec2 uFarTwo;               // from about this distance on blocks are two wide, from twice as far four, and so on; but four only from so far along the ground
uniform sampler2D uFarColourTex;

struct TdBlock {
    bool known, here;               // whether there is ground; whether it is this block that is drawn there
    float top;                      // where its corners lie, over the sea
    ivec2 cell;                     // the ring's cell its middle is in, where in it, how wide it is, the ring's first column
    vec2 part;
    ivec2 ring;
};

/** The ground shown at a place, given as twice its blocks from the eye's: the cell of the finest ring that has some there. */
bool td_far_find(ivec2 twice, out ivec2 cell, out vec2 part, out ivec2 ring) {
    for (int k = td_far_block.w; k < TD_FAR_RINGS; k++) {
        ivec4 r = uFarCorner[k];
        ivec2 from = twice - 2 * r.xy;
        int w = 2 * r.z;
        if (w == 0 || from.x < 0 || from.y < 0) continue;
        cell = from / w;
        if (cell.x >= 16 * TD_FAR_PATCH || cell.y >= 16 * TD_FAR_PATCH) continue;
        int n = cell.y / TD_FAR_PATCH * 16 + cell.x / TD_FAR_PATCH;
        if ((uFarShown[2 * k + (n >> 7)][n >> 5 & 3] >> uint(n & 31) & 1u) == 0u) continue;
        part = vec2(from - cell * w) / float(w);
        cell.x += r.w;
        ring = r.zw;
        return true;
    }
    cell = ivec2(0);
    part = vec2(0.0);
    ring = ivec2(1, 0);
    return false;
}

/** Whether a block lies far enough away to be drawn whole: the same answer for the block itself, its quarters and its neighbours. */
bool td_far_whole(ivec2 first, int size, ivec2 cell, vec2 part) {
    if (size == 0) return true;
    ivec2 of = (uFarOver + first) >> size;    // (its number in the world)
    uint h = uint(of.x) * 0x9E3779B1u ^ uint(of.y) * 0x85EBCA77u ^ uint(size) * 0xC2B2AE3Du;
    h = (h ^ h >> 15) * 0x2C1B3C6Du;
    h = (h ^ h >> 12) * 0x297A2D39u;
    precise float own = 0.88 + 0.24 * float((h ^ h >> 15) >> 8) / 16777216.0, edge = uFarTwo.x * float(1 << size - 1) * own;
    precise float along = size < 2 ? 0.0 : uFarTwo.y * float(1 << (size - 2 >> 1)) * ((size & 1) == 0 ? 1.0 : 1.41421356) * own;
    precise vec3 way = vec3(vec2(2 * first + (1 << size)) * 0.5, uFarFrame.x + texelFetch(uFarHeightTex, cell + ivec2(part + 0.5), 0).x);
    precise float square = dot(way, way), flat_square = dot(way.xy, way.xy);
    return square >= edge * edge && flat_square >= along * along;
}

TdBlock td_far_one_block(ivec2 first, int size) {
    TdBlock b;
    int s = 1 << size;
    b.known = td_far_find(2 * first + s, b.cell, b.part, b.ring);
    b.here = b.known;
    b.top = 0.0;
    if (!b.known) return b;
    // ground and water in the middle, on the triangles of the smooth land
    vec2 x = texelFetch(uFarHeightTex, b.cell + ivec2(1, 0), 0).xy, z = texelFetch(uFarHeightTex, b.cell + ivec2(0, 1), 0).xy;
    bool first_half = b.part.x + b.part.y <= 1.0;
    vec2 o = texelFetch(uFarHeightTex, first_half ? b.cell : b.cell + 1, 0).xy;
    precise vec2 g = first_half ? o + b.part.x * (x - o) + b.part.y * (z - o) : o + (1.0 - b.part.x) * (z - o) + (1.0 - b.part.y) * (x - o);

    ivec2 four = (uFarOver + first >> size + 1 << size + 1) - uFarOver, cell;
    vec2 part;
    ivec2 ring;
    if (!td_far_whole(first, size, b.cell, b.part) || td_far_find(2 * four + 2 * s, cell, part, ring) && td_far_whole(four, size + 1, cell, part)) {
        // (as deep as whatever may be drawn beside it, and no deeper: from the lowest ground around, a step of the next size)
        b.here = false;
        int wide = 1 + s / b.ring.x;
        float low = min(o.x, min(x.x, z.x)), high = max(o.x, max(x.x, z.x));
        for (int k = 0; k < 4; k++) {
            ivec2 at = clamp(b.cell + ivec2((k & 1) == 0 ? -wide : 1 + wide, (k & 2) == 0 ? -wide : 1 + wide), ivec2(b.ring.y, 0), ivec2(b.ring.y, 0) + 16 * TD_FAR_PATCH);
            float h = texelFetch(uFarHeightTex, at, 0).x;
            low = min(low, h);
            high = max(high, h);
        }
        b.top = floor(low) - 1.0 - 2.0 * float(s) * min(1.0, TD_FAR_STEEP * (high - low) / float(b.ring.x));
        return b;
    }
    // whole steps from the sea's level, as high as the blocks are wide on a slope, down to a single block on level ground: there the
    // land would else jump up or down where the size doubles. Land at least the first block over the water beside it, a bed at least one under it
    precise vec2 slope = vec2(x.x - o.x, z.x - o.x) / float(b.ring.x);
    float rise = float(1 << findMSB(int(ceil(float(s) * min(1.0, TD_FAR_STEEP * length(slope)))) - 1) + 1);
    b.top = floor(g.x / rise + 0.5) * rise;
    b.top = g.x > g.y ? max(b.top, floor(g.y) + 1.0) : min(b.top, ceil(g.y) - 1.0);
    return b;
}

vec4 td_far_colour(ivec2 c, vec2 f) {
    vec3 colour = mix(
        mix(texelFetch(uFarColourTex, c, 0).rgb, texelFetch(uFarColourTex, c + ivec2(1, 0), 0).rgb, f.x),
        mix(texelFetch(uFarColourTex, c + ivec2(0, 1), 0).rgb, texelFetch(uFarColourTex, c + ivec2(1, 1), 0).rgb, f.x), f.y);
    return vec4(colour, texelFetch(uFarColourTex, c + ivec2(f + 0.5), 0).a);
}

/** The slope of the land (its rise in x and z), smoothly over the nine corners around. */
vec2 td_far_slope(ivec2 c, vec2 f, ivec2 ring) {
    ivec2 n = c + ivec2(f + 0.5), low = ivec2(ring.y, 0);
    vec2 t = c + f - n, slope = vec2(0.0);
    mat3x2 share = mat3x2(0.5 * (0.5 - t) * (0.5 - t), 0.75 - t * t, 0.5 * (0.5 + t) * (0.5 + t)), rise = mat3x2(t - 0.5, -2.0 * t, t + 0.5);
    for (int k = 0; k < 9; k++) {
        ivec2 d = ivec2(k % 3, k / 3);
        slope += texelFetch(uFarHeightTex, clamp(n + d - 1, low, low + 16 * TD_FAR_PATCH), 0).x * vec2(rise[d.x].x * share[d.y].y, share[d.x].x * rise[d.y].y);
    }
    return slope / float(ring.x);
}

/**
 * A corner of a block: 0 is the last of its top's triangles, 1 of the side towards +x, 2 of the side towards +z, and says what they
 * look like; a side belongs to the higher one of the two blocks.
 */
void td_far_corner() {
    int corner = gl_VertexID & 3, n = gl_VertexID >> 2, size = td_far_block.z, s = 1 << size;
    ivec2 first = td_far_block.xy + (ivec2(n % (TD_FAR_BLOCKS + 1), n / (TD_FAR_BLOCKS + 1)) << size);
    TdBlock own = td_far_one_block(first, size), high = own;
    td_far_face = vec3(0.0, 1.0, 0.0);
    bool shown = own.here;
    if (corner == 1 || corner == 2) {
        TdBlock other = td_far_one_block(first + (corner == 1 ? ivec2(s, 0) : ivec2(0, s)), size);
        td_far_face = corner == 1 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 0.0, 1.0);
        shown = own.known && other.known;
        if (other.top > own.top) {
            high = other;
            td_far_face = -td_far_face;
        }
        shown = shown && high.here;
    }
    td_far_one = shown && corner < 3 ? td_far_colour(high.cell, high.part) : vec4(-1.0);
    td_far_scene = vec3(vec2(first + ivec2(corner & 1, corner >> 1) * s) - uFarIn, uFarFrame.x + own.top).xzy;
    // Near the eye each face has the light of its own direction, as a block of the world. Farther off, where the steps grow small, the
    // big shapes of the land would be lost so: there half of it is that of the land's own slope. (The faces of a slope that are seen
    // together are in the mean as bright as the slope is.)
    float part = 0.25 * log2(max(length(td_far_scene) / (uFarTwo.x * TD_FAR_FROM), 1.0));
    if (part > 0.0 && td_far_one.a >= 0.0) {
        vec2 slope = td_far_slope(high.cell, high.part, high.ring);
        vec3 land = normalize(vec3(-slope.x, 1.0, -slope.y)), seen = max(-land * td_far_scene, vec3(0.0));
        vec3 mean = seen * sign(land) / max(seen.x + seen.y + seen.z, 1e-6);
        td_far_face = normalize(mix(td_far_face, land + 0.5 * (td_far_face - mean), min(2.0 * part, 1.0)));
    }
}
#endif

void main() {
#ifndef TD_FAR_SEA
    if (TD_FAR_LOOK == 1) {
        td_far_corner();
    } else {
#endif
    vec4 ring = uFarRing[td_far_patch.z];
    ivec2 c = ivec2(gl_VertexID % (TD_FAR_PATCH + 1), gl_VertexID / (TD_FAR_PATCH + 1)) + TD_FAR_PATCH * td_far_patch.xy;

    // On a ring's edge the next one out has every second corner only: the others lie down on their neighbours, so that both
    // draw the same lines there.
    int last = int(uFarFrame.y);
    if (c.y == 0 || c.y == last) c.x -= c.x & 1;
    if (c.x == 0 || c.x == last) c.y -= c.y & 1;

    float height = td_far_height(c, int(ring.w));
#ifdef TD_FAR_SEA
    if (TD_FAR_LOOK == 1) {
        // (where a stream is only painted on the ground the sheet lies right under it and would come through the blocks' steps:
        // down with every corner that has no open water at itself or beside it)
        bool wet = false;
        for (int k = 0; k < 9; k++) {
            vec2 h = texelFetch(uFarHeightTex, clamp(c + ivec2(k % 3, k / 3) - 1, ivec2(0), ivec2(last)) + ivec2(int(ring.w), 0), 0).xy;
            wet = wet || h.y > h.x;
        }
        if (!wet) height -= TD_FAR_DOWN;
    }
#else
    td_far_column = int(ring.w);
    ivec2 a = max(c - 1, ivec2(0)), b = min(c + 1, ivec2(last));
    vec2 slope = vec2(td_far_height(ivec2(b.x, c.y), td_far_column) - td_far_height(ivec2(a.x, c.y), td_far_column),
                      td_far_height(ivec2(c.x, b.y), td_far_column) - td_far_height(ivec2(c.x, a.y), td_far_column)) / (vec2(b - a) * ring.z * uFarGrid.x);
    td_far_normal = normalize(vec3(-slope.x, 1.0, -slope.y));
    td_far_cell = vec2(c);
#endif
    // (whole numbers until the last step: a corner two rings share lies at the same place in both)
    vec2 at = (ring.xy + ring.z * vec2(c)) * uFarGrid.x - uFarGrid.yz;
    td_far_scene = vec3(at.x, uFarFrame.x + height, at.y);
#ifndef TD_FAR_SEA
    }
#endif

    float drop = max(td_drop(td_far_scene.xz), uFarCurve * dot(td_far_scene.xz, td_far_scene.xz));
    vec4 clip = uFarProjection * vec4((gbufferModelView * vec4(td_far_scene - vec3(0.0, drop, 0.0), 1.0)).xyz, 1.0);
    // the pack draws into the lower left part of its buffers, and moves the picture by parts of a point from frame to frame
#ifdef TAA
#ifdef TAAU
    const float part = taau_render_scale, shake = 1.0;
#else
    const float part = 1.0, shake = 0.66;
#endif
    vec2 corner = vec2(-clip.w);
    clip.xy = corner + part * (clip.xy - corner) + shake * clip.w * taa_offset;
#endif
    clip.z = clip.z * uFarFrame.z + clip.w * uFarFrame.w;
    gl_Position = clip;
}
