/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    What water does to the light on its way: it takes the red first, then the green (Pope and Fry 1997), so pale sand under
    half a metre of it is already turquoise. Photon knows this for the light the water itself sends back, but lets all of
    what lies behind the water through with one share, the red's, whatever its colour; and it tints the sun's light on
    ground under water as if five blocks of water always stood over it, right up to the water's edge.
*/
#if !defined TD_PHOTON_WATER_COLOUR_INCLUDED
#define TD_PHOTON_WATER_COLOUR_INCLUDED

#include "/include/utility/color.glsl"

// The water's tint (sRGB): the pixel's own in the water program, elsewhere that of the water near the camera (the mod's).
#if defined PROGRAM_GBUFFERS_WATER && defined fsh
#define TD_WATER_TINT tint.rgb
#else
uniform vec3 uWaterTint;
#define TD_WATER_TINT uWaterTint
#endif

// How much of each colour a block of water takes: Photon's setting for clear water, and a third of what the biome's own
// tint asks for, by the rule Photon goes by where it draws the water (0 0 0: no tint known).
vec3 td_water_absorption() {
    vec3 a = vec3(WATER_ABSORPTION_R, WATER_ABSORPTION_G, WATER_ABSORPTION_B) * rec709_to_working_color;
#ifdef BIOME_WATER_COLOR
    vec3 c = TD_WATER_TINT;
    if (c.r + c.g + c.b > 0.0) a = max(a - 0.0495 * (log(srgb_eotf_inv(c) * rec709_to_working_color + 1e-6) + vec3(2.0835, 1.7165, 0.3414)), 0.0);
#endif
    return a;
}

// The way the light has come through still water (blocks) to the place that a straight look down through it meets after so many:
// bent at the surface (index 1.33) it comes up steeply however flat the look is, so shallow water stays clear far out. Where
// it is deep the straight way is kept: nothing of the ground comes up from there.
float td_water_bent(float bent, float straight, float deep) {   // (the two ways; the change by their inverse: the straight one may have no end)
    float t = smoothstep(5.0, 11.7, deep);
    return t >= 1.0 ? straight : 1.0 / mix(1.0 / max(bent, 0.01), 1.0 / max(straight, 0.01), t);
}
float td_water_bent(float straight, float down) {
    float deep = straight * down;
    return td_water_bent(deep / sqrt(1.0 - 0.5625 * (1.0 - down * down)), straight, deep);
}

const float TD_WATER_WET = 0.2;   // how much darker the ground is under water than dry, beyond what the water takes

float td_water_through = 1.0;   // the share of red light this pixel's water lets through (gbuffers_water)

/*
    The water's share of light let through is noted beside the refraction's direction (two numbers of 16 bits, of which 12
    are plenty): the low half of each low byte, together 1..255, and 0 for all that is not water.
*/
vec4 td_water_note(vec4 refraction, float through, bool water) {
    int w = water ? clamp(int(through * 254.0 + 1.5), 1, 255) : 0;
    vec2 low = floor(refraction.yw * 255.0 + 0.5);
    low = low - mod(low, 16.0) + vec2(float(w >> 4), float(w & 15));
    return vec4(refraction.x, low.x * (1.0 / 255.0), refraction.z, low.y * (1.0 / 255.0));
}

// How much more of each colour than of the red comes through water that lets the share through of the red pass.
vec3 td_water_more(float through) {
    vec3 a = td_water_absorption() + WATER_SCATTERING;
    return pow(vec3(clamp(through, 0.02, 1.0)), a / max(a.r, 1e-3) - 1.0);
}

// The same from the note: 1 where there is no water.
vec3 td_water_seen(vec4 refraction) {
    ivec2 low = ivec2(refraction.yw * 255.0 + 0.5) & 15;
    int w = low.x * 16 + low.y;
    return w == 0 ? vec3(1.0) : td_water_more(float(w - 1) * (1.0 / 254.0));
}

/*
    The sun's light on the ground under water. Photon's shadow map holds its colour after TD_WATER_SHADOW blocks of water;
    in shadow maps of 8 bits the last one of blue tells water from coloured glass. way: how far the light really went
    through the water (blocks).
*/
const float TD_WATER_SHADOW = 5.0;

vec3 td_water_shadow_mark(vec3 colour, bool water) {
    colour.b = (2.0 * floor(clamp(colour.b, 0.0, 1.0) * 127.49) + (water ? 1.0 : 0.0)) * (1.0 / 255.0);
    return colour;
}

float td_water_way = 0.0;   // how far the light went through water on its way to this place (blocks)

vec3 td_water_shadow_light(vec3 colour, float way) {
    if ((int(colour.b * 255.0 + 0.5) & 1) == 0) return colour;
    td_water_way = max(td_water_way, way);
    return colour * exp(td_water_absorption() * (TD_WATER_SHADOW - clamp(way, 0.0, 40.0)));
}

#endif // TD_PHOTON_WATER_COLOUR_INCLUDED
