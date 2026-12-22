#version 330

// The depth of the surf's sheet alone (SurfRenderer), drawn before its colour: of several faces of a wave behind each other
// only the nearest then runs the water's shader and mixes with the ground behind it.
#moj_import <minecraft:dynamictransforms.glsl>

in vec4 surf;
in vec2 across;
in vec3 toEye;
in vec3 normal;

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

void main() {
    // (spray, running rivers and the film on the sand lie in one layer; what they show depends on more)
    if (surf.a > 0.52 || open_sheet()) discard;
    fragColor = vec4(0.0);
}
