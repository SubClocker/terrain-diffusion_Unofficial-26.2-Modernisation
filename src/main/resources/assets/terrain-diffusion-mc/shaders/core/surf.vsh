#version 330

// The surf's sheet without shader packs (SurfRenderer). TextureMat carries, by column: the water sprite's place in the
// atlas; the mesh origin's place in the noise (xy), the clock (s), foam on; the origin from the eye.
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

in vec3 Position;
in vec4 Color;
in vec2 mc_midTexCoord;
in vec2 UV0;
in ivec2 UV2;
in vec4 at_midBlock;

uniform sampler2D Sampler2;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 surf;
out vec2 across;
out vec3 toEye;
out vec2 world;
out vec3 normal;
out vec3 light;
out vec2 drift;
out vec3 tint;
out vec3 bed;
out float thrown;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vec3 pos = Position + TextureMat[2].xyz;
    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    surf = vec4(Color.rg, 3.0 * Color.b * Color.b, Color.a);   // (z: the thickness in fours of blocks)
    across = UV0;
    toEye = -pos;
    world = Position.xz + TextureMat[1].xy;
    drift = floor(mc_midTexCoord) / 64.0;   // (how far the waves have carried the water and its foam)
    vec2 o = vec2(UV2) / 32000.0;
    normal = vec3(o.x, 1.0 - abs(o.x) - abs(o.y), o.y);
    if (normal.y < 0.0) normal.xz = (1.0 - abs(normal.zx)) * vec2(o.x >= 0.0 ? 1.0 : -1.0, o.y >= 0.0 ? 1.0 : -1.0);
    normal = normalize(normal);
    light = sample_lightmap(Sampler2, ivec2(0, 240)).rgb;
    tint = at_midBlock.rgb;
    // the ground's colour (SurfMesh.bed); below 0: a thrown lip's
    float w = floor(abs(at_midBlock.w) * 127.0 + 0.5), kind = floor(w / 32.0), shade = (w - 32.0 * kind) / 31.0;
    thrown = at_midBlock.w < 0.0 ? 1.0 : 0.0;
    bed = w < 1.5 ? vec3(0.44, 0.42, 0.30) : 0.5 * shade * shade * (kind < 0.5 ? vec3(1.0) : kind < 1.5 ? vec3(1.05, 1.0, 0.71) : kind < 2.5 ? vec3(1.45, 0.92, 0.55) : vec3(0.82, 1.05, 0.95));
}
