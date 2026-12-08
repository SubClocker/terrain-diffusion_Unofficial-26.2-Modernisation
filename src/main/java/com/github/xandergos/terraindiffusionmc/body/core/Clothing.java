package com.github.xandergos.terraindiffusionmc.body.core;

import java.util.List;

/**
 * Clothing: armour pieces over base clothes, summed into one outfit (ISO 9920 style). Each piece has seven values:
 * insulation ({@code clo}), windproofness, moisture permeability, water uptake, rain shedding, metal cold-conduction
 * and sun absorption. Pure Java.
 */
public final class Clothing {
    private Clothing() {
    }

    /** Body slots and the share of the body surface each covers. */
    public enum Slot {
        HEAD(0.08), CHEST(0.40), LEGS(0.36), FEET(0.08);

        public final double cover;

        Slot(double cover) {
            this.cover = cover;
        }
    }

    /** Base clothes: moisture permeability, water uptake. */
    public static final double BASE_PERM = 0.38, BASE_ABSORB = 1.0;

    /**
     * One worn piece.
     *
     * @param name    what it is (for {@code /td-body})
     * @param clo     dry insulation added, clo
     * @param wind    windproofness 0..1
     * @param perm    moisture permeability index 0..0.5
     * @param absorb  water uptake 0..1 (wet: insulation × (1 − 0.5·w·absorb))
     * @param shed    rain shedding
     * @param conduct metal conduction in cold (insulation × (1 − conduct·clamp((10 − Ta)/30)))
     * @param solar   short-wave absorptivity
     */
    public record Piece(Slot slot, String name, double clo, double wind, double perm, double absorb, double shed,
                        double conduct, double solar) {
        /** The same piece with another slot's insulation. */
        public Piece withClo(double c) {
            return new Piece(slot, name, c, wind, perm, absorb, shed, conduct, solar);
        }

        /** The share of this piece's insulation left when wet {@code w} at air {@code ta}. */
        public double factor(double w, double ta) {
            return (1 - 0.5 * BodyPhysics.clamp01(w) * absorb) * (1 - conduct * coldShare(ta));
        }
    }

    /** How cold it is for metal: 0 at 10 degC and above, 1 at −20 and below. */
    public static double coldShare(double ta) {
        return BodyPhysics.clamp01((10 - ta) / 30);
    }

    /**
     * The whole outfit.
     *
     * @param clo        effective insulation, clo
     * @param windproof  windproof share of the body 0..1
     * @param im         moisture permeability index
     * @param shed       rain shedding 0..0.7
     * @param alphaK     short-wave absorptivity of the body
     * @param baseFactor share of the base clothes' insulation left (wetness)
     * @param dryClo     dry insulation (no wetness, no cold), clo
     */
    public record Outfit(double clo, double windproof, double im, double shed, double alphaK, double baseFactor,
                         double dryClo) {
    }

    /** The outfit of {@code pieces} over base clothes of {@code baseClo} at wetness {@code w} and air {@code ta}. */
    public static Outfit outfit(List<Piece> pieces, double baseClo, double w, double ta) {
        double baseFactor = 1 - 0.5 * BodyPhysics.clamp01(w) * BASE_ABSORB;
        double clo = baseClo * baseFactor, dry = baseClo;
        double wp = 0, cover = 0, perm = 0, shed = 0, solar = 0;
        for (Piece p : pieces) {
            if (p == null) continue;
            double c = p.slot().cover;
            clo += Math.max(0, p.clo()) * p.factor(w, ta);
            dry += Math.max(0, p.clo());
            wp += c * BodyPhysics.clamp01(p.wind());
            perm += c * Math.max(0.02, p.perm());
            solar += c * BodyPhysics.clamp01(p.solar());
            shed += Math.max(0, p.shed());
            cover += c;
        }
        cover = Math.min(1, cover);
        double im = perm + (1 - cover) * BASE_PERM;
        double alpha = Radiant.ALPHA_K * (1 - cover) + solar;
        return new Outfit(clo, BodyPhysics.clamp01(wp), im, Math.min(0.7, shed), alpha, baseFactor, dry);
    }
}
