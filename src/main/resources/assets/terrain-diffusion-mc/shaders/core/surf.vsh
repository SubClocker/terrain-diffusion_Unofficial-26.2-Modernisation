#version 330

// The surf's sheet without shader packs (SurfRenderer). TextureMat carries, by column: the water sprite's place in the
// atlas; the mesh origin's place in the noise (xy), the clock (s), foam on; the origin from the eye.
#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

in vec3 Position;
in vec4 Color;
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
out vec3 tint;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vec3 pos = Position + TextureMat[2].xyz;
    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    surf = Color;
    across = UV0;
    toEye = -pos;
    world = Position.xz + TextureMat[1].xy;
    vec2 o = vec2(UV2) / 32000.0;
    normal = vec3(o.x, 1.0 - abs(o.x) - abs(o.y), o.y);
    if (normal.y < 0.0) normal.xz = (1.0 - abs(normal.zx)) * vec2(o.x >= 0.0 ? 1.0 : -1.0, o.y >= 0.0 ? 1.0 : -1.0);
    normal = normalize(normal);
    light = sample_lightmap(Sampler2, ivec2(0, 240)).rgb;
    tint = at_midBlock.rgb;
}
