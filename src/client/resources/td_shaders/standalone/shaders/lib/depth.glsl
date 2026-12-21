/*
    What is drawn along a pixel: its view-space position and its distance from the eye (blocks),
    vanilla terrain first, then the nearer of Distant Horizons' and Voxy's level-of-detail terrain;
    -1 for open sky.

    Voxy (0.2.19+) gives every program of a pack with a voxy.json its depth buffers
    (vxDepthTexOpaque, vxDepthTexTrans: the opaque LODs, and the opaque ones with the translucent
    ones over them) and its projection (vxProj, vxProjInv; the view matrix is the game's), and
    defines VOXY while it draws. Its LODs stay out of the vanilla depth buffer
    (excludeLodsFromVanillaDepth in voxy.json).
*/
uniform sampler2D depthtex0;
uniform mat4 gbufferProjectionInverse;

#ifdef DISTANT_HORIZONS
uniform sampler2D dhDepthTex0;
uniform mat4 dhProjectionInverse;
#endif

#ifdef VOXY
uniform sampler2D vxDepthTexTrans;
uniform mat4 vxProjInv;
#endif

const int TD_HIT_SKY = 0, TD_HIT_VANILLA = 1, TD_HIT_DH = 2, TD_HIT_VOXY = 3;

vec3 td_unproject(mat4 projectionInverse, vec2 uv, float depth) {
    vec4 v = projectionInverse * vec4(vec3(uv, depth) * 2.0 - 1.0, 1.0);
    return v.xyz / v.w;
}

// What the pixel sees (TD_HIT_*), with its view-space position and distance (blocks, -1 for the sky).
int td_scene_hit(vec2 uv, out vec3 viewPos, out float dist) {
    float depth = texture(depthtex0, uv).r;
    viewPos = td_unproject(gbufferProjectionInverse, uv, depth);
    dist = -1.0;
    if (depth < 1.0) {
        dist = length(viewPos);
        return TD_HIT_VANILLA;
    }
    int hit = TD_HIT_SKY;
#ifdef DISTANT_HORIZONS
    float dhDepth = texture(dhDepthTex0, uv).r;
    if (dhDepth < 1.0) {
        viewPos = td_unproject(dhProjectionInverse, uv, dhDepth);
        dist = length(viewPos);
        hit = TD_HIT_DH;
    }
#endif
#ifdef VOXY
    // (0 while Voxy has no depth buffer yet: an unbound texture reads 0, not "nothing here")
    float vxDepth = texture(vxDepthTexTrans, uv).r;
    if (vxDepth > 0.0 && vxDepth < 1.0) {
        vec3 v = td_unproject(vxProjInv, uv, vxDepth);
        float d = length(v);
        if (hit == TD_HIT_SKY || d < dist) {
            viewPos = v;
            dist = d;
            hit = TD_HIT_VOXY;
        }
    }
#endif
    return hit;
}

float td_scene_distance(vec2 uv, out vec3 viewPos) {
    float dist;
    td_scene_hit(uv, viewPos, dist);
    return dist;
}
