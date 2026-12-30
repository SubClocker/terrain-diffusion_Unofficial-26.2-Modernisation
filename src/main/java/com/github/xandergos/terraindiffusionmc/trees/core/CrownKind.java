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
    SCREW_PINE(Leaf.SWORD, 34, 1.7f, 0.085f, 84, -35, 70, 0, 4, 0, Fruit.BALL, 0x88AE58, 0f),
    /** Agave: a ground rosette of stout blue-grey leaves. */
    AGAVE(Leaf.SWORD, 30, 1.15f, 0.12f, 82, 4, 8, 0, 0, 0, Fruit.SPIKE, 0x93AFA0, 0f),

    // Low shrubs, whose small leaves blocks of leaves would show as cubes. Sprays of twigs stand out from a short stock.
    //        fine    sprays height radius widest upright leaves  flowers  share  bark
    /** Artemisia tridentata: silvery and round on a twisted stock. */
    SAGEBRUSH(true, 42, 1.15f, 0.78f, 0.62f, 0.55f, 0xA9B79C, 0xC9C27A, 0.08f, 0x8A7A66),
    /** Atriplex: pale, dense, close to the ground. */
    SALTBUSH(false, 34, 1.0f, 0.85f, 0.35f, 0.3f, 0xB7BE9F, 0, 0f, 0x9A8E78),
    /** Larrea: a thin vase of bare grey stems with small olive leaves at their ends. */
    CREOSOTE(true, 48, 1.95f, 1.15f, 0.85f, 0.75f, 0x8E9A4C, 0xE8CE4A, 0.12f, 0x6E665C),
    /** Adenostoma: dark, dense and needle-leaved. */
    CHAMISE(true, 62, 1.85f, 0.95f, 0.6f, 0.65f, 0x6F8A48, 0xE9E3CC, 0.14f, 0x6B4A36),
    /** Protea: leathery leaves and big flower heads. */
    PROTEA(false, 54, 1.9f, 0.95f, 0.55f, 0.55f, 0x86A35E, 0xD9708C, 0.2f, 0x7A6048),
    /** Betula nana: small round leaves on wiry stems lying over the ground. */
    DWARF_BIRCH(false, 20, 0.62f, 0.85f, 0.4f, 0.25f, 0x86A44A, 0, 0f, 0x6B4538),
    /** Salix arctica: a mat a hand high. */
    MAT_WILLOW(false, 14, 0.36f, 0.95f, 0.3f, 0.12f, 0x97AD62, 0xD8CF9A, 0.15f, 0x7A5A3C),
    /** Calluna and Erica: low, dense, purple in flower. */
    HEATHER(true, 17, 0.52f, 0.62f, 0.55f, 0.8f, 0x6E8248, 0xA86BB0, 0.85f, 0x6A5040),
    /** Vaccinium myrtillus: fresh green, knee-high. */
    BILBERRY(false, 14, 0.42f, 0.62f, 0.5f, 0.6f, 0x86B24A, 0x3E4266, 0.12f, 0x6E7A40),
    /** Ulex: spiny, dark green, yellow with flowers. */
    GORSE(true, 62, 1.6f, 1.0f, 0.45f, 0.6f, 0x5F7F3E, 0xF2C92E, 0.75f, 0x6B5638),
    /** Cytisus and Genista: green rods without leaves, yellow flowers. */
    BROOM(true, 60, 1.95f, 0.9f, 0.8f, 0.92f, 0x7A9A44, 0xF4D23C, 0.6f, 0x6E8A40),
    /** Lavandula: a grey-green cushion with purple spikes. */
    LAVENDER(true, 24, 0.72f, 0.6f, 0.7f, 0.85f, 0x9DAE8C, 0x8A70C4, 0.8f, 0x8A7C68),
    /** Rosmarinus: dark upright twigs, pale blue flowers. */
    ROSEMARY(true, 46, 1.15f, 0.72f, 0.6f, 0.8f, 0x748C62, 0x8FA6DC, 0.16f, 0x7C6A56),
    /** Cistus: soft grey-green leaves, white and pink flowers. */
    ROCKROSE(false, 34, 0.95f, 0.75f, 0.55f, 0.5f, 0x97A878, 0xF3E4EA, 0.2f, 0x7A5C46),
    /** Azorella and other cushion plants of high mountains. */
    CUSHION(true, 13, 0.34f, 0.7f, 0.1f, 0.2f, 0x86A04C, 0xE9E4B0, 0.12f, 0x6E6248),
    /** Fouquieria: tall wands from the ground, red at the tips. */
    OCOTILLO(Leaf.WANDS, 13, 4.6f, 1.6f, 0.9f, 0.9f, 0x7E8F4C, 0xD8432A, 0.9f, 0x7C705E),
    /** Opuntia: flat round pads growing on pads, with fruit on their edges. */
    PRICKLY_PEAR(Leaf.PADS, 11, 1.6f, 0.36f, 0.5f, 0.5f, 0x86A85E, 0xB23A4E, 0.4f, 0x7E9A5E),
    /** Cylindropuntia: jointed arms in a halo of straw-coloured spines. */
    CHOLLA(Leaf.JOINTS, 13, 1.9f, 0.09f, 0.5f, 0.5f, 0x8FA067, 0xE2D49A, 1f, 0x6E5C48),
    /** The tufts of twigs at the ends of small gnarled trees: tree heath, tamarisk... */
    TUFT_HEATH(true, 30, 0.95f, 0.75f, 0.55f, 0.75f, 0x6B8A4A, 0xF0ECE0, 0.3f, 0x7A5C44),
    /** ...frankincense and myrrh, */
    TUFT_DRY(false, 22, 0.75f, 0.8f, 0.5f, 0.45f, 0x8FA35C, 0xEFE6CE, 0.08f, 0xB39A78),
    /** ...tamarisk, a haze of grey-green twigs with pink flowers, */
    TUFT_TAMARISK(true, 34, 1.2f, 1.0f, 0.5f, 0.3f, 0x9DB58A, 0xE6A9BC, 0.35f, 0x7E5A48),
    /** ...saxaul, green twigs without leaves. */
    TUFT_SAXAUL(true, 26, 1.0f, 0.85f, 0.55f, 0.55f, 0x9AA672, 0, 0f, 0x8A8068),
    /** Banksia: tufts of saw-edged leaves round orange candles. */
    BANKSIA(true, 30, 1.15f, 0.85f, 0.55f, 0.6f, 0x7C9456, 0xE0A03C, 0.3f, 0x7A6048),
    /** Cecropia: a few big hand-shaped leaves at the end of every arm. */
    CECROPIA(Leaf.FAN, 13, 0.5f, 0.62f, 66, -22, 10, 12, 2, 0, Fruit.NONE, 0x92B46C, 0f),
    /** Aloidendron: small rosettes of thick blue-green leaves at the ends of the arms. */
    QUIVER(Leaf.SWORD, 30, 1.0f, 0.105f, 84, -18, 14, 0, 2, 0, Fruit.NONE, 0x93AF9A, 0f),
    // (New kinds go to the end: worlds keep the place of a kind in this list.)
    /** Eriophorum: a tuft of thin sedge leaves and stalks with white cotton. */
    COTTONGRASS(true, 20, 0.66f, 0.36f, 0.95f, 0.96f, 0x93A65A, 0xF6F5EC, 0.75f, 0x8D9C56),
    /** Empetrum: a dark mat of needle leaves with black berries. */
    CROWBERRY(true, 15, 0.27f, 0.68f, 0.3f, 0.35f, 0x5F7B3C, 0x27252D, 0.22f, 0x6A4A36),
    /** Rubus chamaemorus: a few round leaves on short stalks and orange berries. */
    CLOUDBERRY(false, 8, 0.29f, 0.5f, 0.8f, 0.55f, 0x86AB4E, 0xF09A32, 0.3f, 0x7A6A40),
    /** Cladonia: cream-white cushions of finely branched reindeer lichen. */
    REINDEER_LICHEN(true, 42, 0.17f, 0.46f, 0.3f, 0.45f, 0xDDE0BC, 0xEDEED2, 0.12f, 0xC6C9A2);

    public enum Leaf {
        FEATHER, FAN, FERN, SWORD, BUSH, WANDS, PADS, JOINTS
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
    /** Low shrubs: fine twigs or small broad leaves, height share at which they are widest, how upright the sprays stand. */
    public final boolean fine;
    public final float widest, upright;
    /** Colour of flowers or berries, the share of sprays that carry them, colour of the twigs. */
    public final int bloom;
    public final float blooms;
    public final int twig;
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
        this.fine = false;
        this.widest = upright = blooms = 0;
        this.bloom = twig = 0xFFFFFF;
    }

    CrownKind(boolean fine, int sprays, float height, float radius, float widest, float upright, int colour, int bloom, float blooms, int twig) {
        this(Leaf.BUSH, fine, sprays, height, radius, widest, upright, colour, bloom, blooms, twig);
    }

    CrownKind(Leaf leaf, int sprays, float height, float radius, float widest, float upright, int colour, int bloom, float blooms, int twig) {
        this(leaf, true, sprays, height, radius, widest, upright, colour, bloom, blooms, twig);
    }

    CrownKind(Leaf leaf, boolean fine, int sprays, float height, float radius, float widest, float upright, int colour, int bloom, float blooms, int twig) {
        this.leaf = leaf;
        this.fine = fine;
        this.leaves = sprays;
        this.length = height;
        this.half = radius;
        this.widest = widest;
        this.upright = upright;
        this.colour = colour;
        this.bloom = bloom;
        this.blooms = blooms;
        this.twig = twig;
        this.young = old = bend = fold = shaft = 0;
        this.dead = skirt = 0;
        this.fruit = Fruit.NONE;
    }

    /** Whether this is a low shrub or a tuft of twigs, not a rosette of big leaves. */
    public boolean shrub() {
        return leaf == Leaf.BUSH || leaf == Leaf.WANDS || leaf == Leaf.PADS || leaf == Leaf.JOINTS;
    }

    /**
     * Whether it also grows among the plants of the ground ({@code crown:} in species_v1.txt), which give way to the trees round them
     * while land is made.
     */
    public boolean low() {
        return switch (this) {
            case HEATHER, BILBERRY, CUSHION, TUFT_HEATH, COTTONGRASS, CROWBERRY, CLOUDBERRY, REINDEER_LICHEN -> true;
            default -> false;
        };
    }

    public static CrownKind of(String id) {
        for (CrownKind k : values()) if (k.id.equals(id)) return k;
        return null;
    }

    /** Sizes a crown grows through, as shares of the full one. */
    public static final float[] SIZES = {0.35f, 0.55f, 0.8f, 1f};
}
