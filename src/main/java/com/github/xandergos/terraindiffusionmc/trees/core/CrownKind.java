package com.github.xandergos.terraindiffusionmc.trees.core;

import java.util.Locale;

/**
 * Crowns that are one tuft of big leaves at the end of a stem: palms, tree ferns and the rosettes of dragon trees,
 * Joshua trees and grass trees. The leaves stand in the golden-angle spiral (137.5 degrees), the young ones upright
 * in the middle, the old ones hanging (Tomlinson 1990, The Structural Biology of Palms; Prusinkiewicz and
 * Lindenmayer 1990 for the spiral).
 */
public enum CrownKind {
    /** Cocos nucifera: long arching leaves with hanging leaflets, bunches of nuts. */
    COCONUT(Leaf.FEATHER, 25, 4.5f, 0.86f, 80, -38, 78, -30, 2, 0, Fruit.NUTS, 0x93B94E, 0f),
    /** Phoenix dactylifera: many stiff grey-green leaves with raised leaflets, strings of dates. */
    DATE(Leaf.FEATHER, 36, 3.5f, 0.52f, 84, -38, 38, 28, 5, 0, Fruit.DATES, 0x9DB488, 0f),
    /** Washingtonia: fans on long stalks over a skirt of dead leaves. */
    WASHINGTONIA(Leaf.FAN, 26, 1.35f, 1.05f, 84, -32, 22, 24, 0, 3, Fruit.NONE, 0x93BC5E, 0f),
    /** Chamaerops humilis: low clumps of small stiff fans. */
    DWARF_FAN(Leaf.FAN, 14, 0.62f, 0.62f, 80, -5, 8, 30, 2, 0, Fruit.NONE, 0x98B67E, 0f),
    /** Roystonea: a smooth green shaft and few big arching leaves. */
    ROYAL(Leaf.FEATHER, 15, 4.1f, 0.84f, 76, -22, 62, -8, 0, 0, Fruit.NONE, 0x7FB84A, 1.5f),
    /** Elaeis guineensis: a big untidy crown, dark red fruit deep in it. */
    OIL(Leaf.FEATHER, 32, 4.1f, 0.78f, 82, -50, 58, -14, 6, 0, Fruit.OIL, 0x78A843, 0f),
    /** Sabal palmetto: a round head of big folded fans. */
    SABAL(Leaf.FAN, 26, 1.3f, 1.12f, 84, -62, 34, 42, 4, 0, Fruit.NONE, 0x87AE62, 0f),
    /** Nypa fruticans: a tuft of tall upright leaves out of the mud. */
    NIPA(Leaf.FEATHER, 9, 6.3f, 1.0f, 86, 56, 34, 10, 1, 0, Fruit.BALL, 0x93B955, 0f),
    /** Hyphaene thebaica: small stiff fans at the end of every arm. */
    DOUM(Leaf.FAN, 17, 0.95f, 0.8f, 84, -40, 15, 34, 3, 0, Fruit.BALL, 0x9FB478, 0f),
    /** Serenoa repens: fans just over the ground on a creeping stem. */
    SAW(Leaf.FAN, 11, 0.8f, 0.66f, 70, 8, 8, 26, 1, 0, Fruit.NONE, 0x92B878, 0f),
    /** Euterpe: slender stems in the rainforest, few leaves with hanging leaflets. */
    ACAI(Leaf.FEATHER, 10, 2.8f, 0.8f, 70, -14, 72, -44, 0, 0, Fruit.BERRIES, 0x76B244, 0.8f),
    /** Raphia: the longest leaves of all plants on a short stem. */
    RAFFIA(Leaf.FEATHER, 14, 7.0f, 1.05f, 86, 28, 58, -6, 2, 0, Fruit.NONE, 0x7DAA48, 0f),
    /** Cyathea and Dicksonia: tree ferns. */
    TREE_FERN(Leaf.FERN, 20, 2.9f, 0.62f, 62, -12, 46, 4, 4, 0, Fruit.NONE, 0x86BE4C, 0f),
    /** Dracaena draco: a dense tuft of blue-green swords at the end of every twig. */
    DRAGON(Leaf.SWORD, 40, 0.95f, 0.075f, 84, -30, 10, 0, 0, 0, Fruit.NONE, 0x90A98A, 0f),
    /** Yucca brevifolia: short stiff daggers over a sleeve of dead ones. */
    JOSHUA(Leaf.SWORD, 40, 0.55f, 0.06f, 86, -25, 4, 0, 14, 0, Fruit.NONE, 0x9DAF78, 0f),
    /** Dendrosenecio: a cabbage of broad leaves over a thick sleeve of dead ones. */
    GROUNDSEL(Leaf.SWORD, 26, 0.8f, 0.17f, 86, -20, 24, 0, 16, 0, Fruit.NONE, 0x9CB884, 0f),
    /** Xanthorrhoea: a sphere of grass on a black stump, with a flower spike in some years. */
    GRASS_TREE(Leaf.SWORD, 64, 1.25f, 0.035f, 88, -40, 46, 0, 16, 0, Fruit.SPIKE, 0x9DB25E, 0f),
    /** Pandanus: long swords in three spiral rows on stilt-rooted stems. */
    SCREW_PINE(Leaf.SWORD, 34, 1.7f, 0.085f, 84, -35, 70, 0, 4, 0, Fruit.BALL, 0x88AE58, 0f);

    public enum Leaf {
        FEATHER, FAN, FERN, SWORD
    }

    public enum Fruit {
        NONE, NUTS, DATES, OIL, BALL, BERRIES, SPIKE
    }

    public final Leaf leaf;
    /** Number of living leaves, their length (stalk length of fans), and half width (radius of fans), in blocks. */
    public final int leaves;
    public final float length, half;
    /** Elevation of the youngest and the oldest leaf, bend over the length, rise of the leaflets over the leaf's plane (degrees). */
    public final float young, old, bend, fold;
    /** Dead leaves hanging under the crown, and blocks of stem they cover. */
    public final int dead, skirt;
    public final Fruit fruit;
    public final int colour;
    /** Smooth green shaft between stem and leaves (blocks). */
    public final float shaft;
    public final String id = name().toLowerCase(Locale.ROOT);

    CrownKind(Leaf leaf, int leaves, float length, float half, float young, float old, float bend, float fold, int dead, int skirt,
              Fruit fruit, int colour, float shaft) {
        this.leaf = leaf;
        this.leaves = leaves;
        this.length = length;
        this.half = half;
        this.young = young;
        this.old = old;
        this.bend = bend;
        this.fold = fold;
        this.dead = dead;
        this.skirt = skirt;
        this.fruit = fruit;
        this.colour = colour;
        this.shaft = shaft;
    }

    public static CrownKind of(String id) {
        for (CrownKind k : values()) if (k.id.equals(id)) return k;
        return null;
    }

    /** Sizes a crown grows through, as shares of the full one. */
    public static final float[] SIZES = {0.35f, 0.55f, 0.8f, 1f};
}
