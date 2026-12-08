package com.github.xandergos.terraindiffusionmc.body.core;

/**
 * What the body feels at one moment (filled by the game side, read by {@link BodyPhysics} and {@link FeltIndex}).
 * Plain mutable fields; units in the comments. Pure Java.
 */
public final class BodyInputs {
    /** Air temperature at the body (the room's indoors), degC. */
    public double ta = 22;
    /** Relative humidity 0..1 at {@link #ta}. */
    public double rh = 0.5;
    /** Mean radiant temperature, degC (sun, shade, sky, ground and heat sources). */
    public double tmrt = 22;
    /** Air speed relative to the body, gusts included, m/s. */
    public double v = 0.1;
    /** Walking speed for the clothing's pumping (ISO 9920), m/s 0..1.2. */
    public double walk;
    /** Activity, MET (1 MET = 58.2 W/m²), before food. */
    public double met = 1.2;
    /** Metabolic multiplier from food (1 fed, 0.9 hungry, 0.8 starving). */
    public double mFactor = 1;
    /** Shivering capacity multiplier from food (1, 0.5, 0.25). */
    public double shivCap = 1;
    /** Extra metabolic heat (W/m²): diet-induced thermogenesis; hooks for #70 (stew, potions). */
    public double extraM;
    /** Effective dry insulation of the whole outfit, clo (base clothes, armour; wetness and metal cold already in). */
    public double clo = 0.5;
    /** Windproof share of the outfit 0..1. */
    public double windproof;
    /** Moisture permeability index i_m of the outfit (normal clothes 0.38). */
    public double im = 0.38;
    /** Share of the body in water (or powder snow) 0..1. */
    public double fImm;
    /** Water (or snow) temperature, degC. */
    public double tw = 10;
    /** Water speed relative to the body, m/s. */
    public double vWater;
    /** Heat transfer coefficient of the immersing medium, W/m²K; NaN: water by {@link #vWater}. */
    public double hImm = Double.NaN;
    /** Wetting by precipitation, wetness per physiological second (already reduced by the armour's shedding). */
    public double wetRate;
    /** Creative, spectator, invulnerable: the core relaxes to 37 and the body dries. */
    public boolean immune;

    /** Vapour pressure of the air, kPa. */
    public double pa() {
        return rh * Psychro.es(ta);
    }

    public BodyInputs copy() {
        BodyInputs b = new BodyInputs();
        b.ta = ta; b.rh = rh; b.tmrt = tmrt; b.v = v; b.walk = walk; b.met = met; b.mFactor = mFactor;
        b.shivCap = shivCap; b.extraM = extraM; b.clo = clo; b.windproof = windproof; b.im = im; b.fImm = fImm;
        b.tw = tw; b.vWater = vWater; b.hImm = hImm; b.wetRate = wetRate; b.immune = immune;
        return b;
    }
}
