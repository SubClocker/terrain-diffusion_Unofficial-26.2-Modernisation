#version 330

// The depth of the surf's sheet alone (SurfRenderer), drawn before its colour: of several faces of a wave behind each other
// only the nearest then runs the water's shader and mixes with the ground behind it.
in vec4 surf;

out vec4 fragColor;

void main() {
    // (spray, running rivers and the film on the sand lie in one layer; what they show depends on more)
    if (surf.a > 0.52) discard;
    fragColor = vec4(0.0);
}
