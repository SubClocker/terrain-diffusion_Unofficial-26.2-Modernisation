/*
    Terrain Diffusion (added to a local copy of Photon by the mod's patcher).
    Caustics: the light the waves gather and spread on the ground under water, worked out where it lands, for the depth
    that is there. (Photon draws them into the shadow map, on the water's surface, as they would fall 5 blocks further down.)

    A ray that enters a surface of slope s is turned by (1 - 1/n) s = s / 4, so at depth h it lands h s / 4 further on, and the
    light on the ground is as many times brighter as those landing places lie closer together than the rays did: one over the
    determinant of 1 + (h / 4) times the surface's second derivatives. A wave of amplitude a and wavenumber k gathers the light in a
    line at the depth 4 / (a k^2) below its crests. Deeper than that its rays have crossed and spread again: waves that short
    draw nothing sharp there, they blur what the longer ones draw. So at every depth the net is drawn by the waves that
    focus near it: a hand wide at half a metre, half a metre wide at four. The sun is a disc of half a degree: the least blur.
*/
#if !defined TD_PHOTON_CAUSTICS_INCLUDED
#define TD_PHOTON_CAUSTICS_INCLUDED

#include "/include/td/td_photon_waves.glsl"
#include "/include/td/td_photon_lee.glsl"

const float TD_CAUSTIC_BEND = 0.25;      // 1 - 1 / 1.333
const float TD_CAUSTIC_FOCUS = 0.55;     // root mean square of (h / 4) x the second derivatives up to which waves are drawn

// The light at a place (scene, blocks) under water of the depth h (blocks, straight up), as a multiple of what falls
// through a flat surface; sun: the direction to the light.
float td_caustics(vec3 scene, float h, vec3 sun) {
    if (!td_waves_on() || h < 0.03 || sun.y < 0.05) return 1.0;
    float footprint = 0.0015 * length(scene);   // (about a pixel at 1080 lines)
    // where the light came in: bent towards the vertical
    float down = sqrt(1.0 - 0.5625 * (1.0 - sun.y * sun.y));
    vec2 p = scene.xz + sun.xz * (0.75 / down * h);
    TdSea sea = td_wave_in_lee(td_wave_sea(td_wave_world(p), float(cameraPositionInt.y) + cameraPositionFract.y + scene.y + h), td_open_water(p));
    TdWaveState st = td_wave_prepare_sea(sea, p, h, 1.0);
    if (st.calm) return 1.0;
    float mpb = td_wave_mpb(), carry = TD_CAUSTIC_BEND * h / down * WATER_WAVE_STRENGTH, sum = 0.0, drawn = 0.0, loose = 0.0, finest = 0.0;
    int n = td_wave_bands(), last = -1;
    float share[TD_BANDS];
    // the waves that focus no higher than the ground; what the others do to the light is a blur
    for (int b = 0; b < TD_BANDS; b++) {
        share[b] = 0.0;
        if (b >= n) continue;
        float sd = td_wave_sd(st, b, mpb);
        if (sd <= 0.0) continue;
        TdBand k = td_wave_band(b);
        float k2 = k.cell.w * mpb, steep = sd * k2, bend = carry * steep * k2;
        sum += bend * bend;
        float s = 1.0 / (1.0 + pow(sum / (TD_CAUSTIC_FOCUS * TD_CAUSTIC_FOCUS), 2.0));
        // (a net too fine for the pixels: a blur as well)
        s *= 1.0 - smoothstep(0.3, 1.6, footprint * k2);
        share[b] = s * step(0.02, s);
        drawn += share[b] * share[b] * bend * bend;
        loose += (1.0 - s * s) * steep * steep;
        if (share[b] > 0.0) last = b;
        finest = max(finest, k2 * smoothstep(0.02, 0.2, share[b]));
    }
    if (last < 0 || finest <= 0.0) return 1.0;
    float blur = max(sqrt(loose * 0.5) * carry, 0.0017 * h / down);   // (standard deviation, blocks)
    // the slopes at three places a tenth of a wave apart, then again where the light of this place really came in
    float e = 0.6 / finest, size = max(2.0 * blur, footprint);
    vec2 at = td_wave_p(p), a = vec2(0.0), dx = vec2(0.0), dz = vec2(0.0);
    for (int step_ = 0; step_ < 2; step_++) {
        vec2 q = at - carry * a;
        a = vec2(0.0); dx = vec2(0.0); dz = vec2(0.0);
        for (int b = 0; b <= last; b++) {
            if (share[b] <= 0.0) continue;
            TdBand k = td_wave_band(b);
            float lod = td_wave_lod(k, size);
            if (lod >= 4.0) break;
            float steep = share[b] * td_wave_sd(st, b, mpb) * k.cell.w * mpb;
            TdPlace here = td_wave_place(b, k, q, td_wave_turned(st, b));
            a += steep * td_wave_read(b, k, here, vec2(0.0), lod).zw;
            if (step_ == 0) continue;
            dx += steep * td_wave_read(b, k, here, vec2(e, 0.0), lod).zw;
            dz += steep * td_wave_read(b, k, here, vec2(0.0, e), lod).zw;
        }
    }
    // (rays are turned up the slope: under a crest they come together)
    dx = (dx - a) / e;
    dz = (dz - a) / e;
    float det = (1.0 + carry * dx.x) * (1.0 + carry * dz.y) - carry * carry * dx.y * dz.x;
    // the lines have the width of the blur
    float soft = 0.16 + 0.6 * blur * finest;
    float light = 1.0 / sqrt(det * det + soft * soft);
    // (the mean over the ground stays one: averaged over random seas for bends of up to 0.7 and a softness of 0.16 to 1)
    light *= sqrt(1.0 + soft * soft) / (1.0 + drawn * (0.09 / soft - 0.36));
    return max(mix(1.0, light, WATER_CAUSTICS_INTENSITY), 0.0);
}

#endif // TD_PHOTON_CAUSTICS_INCLUDED
