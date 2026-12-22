package com.github.xandergos.terraindiffusionmc.village.building;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Walls that look as if they had stood there for a while: which block a course of local stone, brick or tile shows at a
 * place in the world. Houses, garden walls, kerbs and bridges all ask here, so a garden wall and the house behind it are of
 * one piece.
 *
 * <p>Everything follows causes, not dice. The stone is the settlement's own ({@link Palette#rubbleStem}). Moss sits where it is
 * damp: in the lowest courses (splash and rising damp), on the side away from the sun, by water, on tops without a coping; it is
 * scaled by the moisture of the climate and missing under eaves. Cracks sit at weak spots of old, poorly kept walls. Squared
 * stones make the foot and a levelling course every few rows, other stones lie scattered singly. Moss and cracks come in patches a
 * few blocks wide with soft edges. All of it is noise over world coordinates, so it runs on from one structure into the next and
 * over chunk borders. A form (stairs, slab, wall block) that a variant does not have
 * passes the patch over. Only blocks of nearly the same brightness are mixed (at most 8 steps of CIE lightness apart in the
 * game's own textures; {@code StoneworkCheck} measures it, also in resource packs), so the mix stays calm with any pack.
 */
public final class Stonework {
    /** What the masonry is for. */
    public enum Use {
        /** Field stone and quarry rubble: plinths, garden walls, ground floors. */
        RUBBLE,
        /** Squared stone: corners, lintels, arches, rich fronts. */
        DRESSED,
        /** Brick, also where a region has no stone. */
        BRICK,
        /** Clay roof tiles. */
        TILE
    }

    /** Block shape; stairs, slabs and walls come in their default state. */
    public enum Form { FULL, STAIRS, SLAB, WALL }

    private Stonework() {
    }

    // ================================================================================================= causes

    /**
     * How damp a spot is, 0..1.
     *
     * @param above     courses over the ground at the foot of the wall (0 = the lowest visible one)
     * @param out       the side the face looks to in the world; null for a free-standing wall or a top
     * @param sheltered under eaves, a jetty or a coping
     * @param water     distance to open water in blocks (large when there is none)
     */
    public static double damp(Palette p, int above, Direction out, boolean sheltered, int water) {
        double wet = p.wet();
        if (wet <= 0) return 0;
        double low = above <= 0 ? 1 : above == 1 ? 0.7 : above == 2 ? 0.35 : 0.14;
        Direction shade = p.south() ? Direction.SOUTH : Direction.NORTH;
        double side = out == null || out.getAxis().isVertical() ? 0.75 : out == shade ? 1 : out == shade.getOpposite() ? 0.4 : 0.68;
        double d = wet * low * side;
        if (water < 7) d += wet * 0.3 * (1 - Math.max(0, water) / 7.0);
        if (sheltered) d *= above <= 0 ? 0.4 : 0.08;
        return Math.min(1, d);
    }

    /**
     * How worn a spot is, 0..1.
     *
     * @param age      0 new .. 1 old
     * @param upkeep   0 neglected .. 1 well kept
     * @param weakSpot corners, beside and above openings, the foot of a wall on a slope: where walls crack
     */
    public static double wear(double age, double upkeep, boolean weakSpot) {
        return Math.max(0, Math.min(1, age * (1.15 - 0.75 * upkeep) * (weakSpot ? 1 : 0.35)));
    }

    // ================================================================================================= the block

    private static final int BASE = 0, BIG = 1, SECOND = 2, MOSS = 3, CRACK = 4;

    /**
     * The block at a place in the world.
     *
     * @param above courses over the ground at the foot of the wall; for tiles 0 on the edge of a roof, 1 in the slope, 2 on a wall
     * @param damp  {@link #damp}
     * @param wear  {@link #wear}
     */
    public static BlockState block(Palette p, Use use, Form form, int x, int y, int z, int above, double damp, double wear) {
        BlockState[][] t = table(switch (use) {
            case RUBBLE -> p.rubbleStem();
            case DRESSED -> p.dressedStem();
            case BRICK -> p.arid() ? "mud_brick" : "brick";
            case TILE -> "tile";
        });
        int f = form.ordinal();
        double fray = 0.5 + hash(x, y, z, 1);   // soft edges
        if (use == Use.TILE) {   // single tiles and short rows in the slope; the edge of a roof is one kind of tile throughout
            if (above <= 0) return t[BASE][f];
            if (damp > 0 && t[MOSS][f] != null && patch(x, 0, z, 2, 1, 11) < damp * fray) return t[MOSS][f];
            return above == 1 && t[SECOND][f] != null && patch(x, 0, z, 2, 1, 37) < (0.07 + 0.2 * wear) * fray ? t[SECOND][f] : t[BASE][f];
        }
        // every course is laid on its own: it runs a little further or less far than the one below
        int sx = x + (int) (4 * hash(0, y, 0, 7)), sz = z + (int) (4 * hash(0, y, 0, 8));
        if (damp > 0 && t[MOSS][f] != null && patch(sx, y, sz, 4, 2, 11) < damp * 0.8 * fray) return t[MOSS][f];
        if (wear > 0 && t[CRACK][f] != null && patch(sx, y, sz, 3, 3, 23) < wear * 0.5 * fray) return t[CRACK][f];
        // the foot and a levelling course every few rows are of squared stone, between them single stones of another kind lie scattered
        if (t[BIG][f] != null && (above <= 0 ? patch(sx, 0, sz, 9, 1, 5) < 0.8 : above % 4 == 3)) return t[BIG][f];
        double h = hash(x, y, z, 29);
        return t[BIG][f] != null && h < 0.025 ? t[BIG][f] : t[SECOND][f] != null && h < 0.13 ? t[SECOND][f] : t[BASE][f];
    }

    /** A block that stands in the open with nothing known about it but the climate: foundations, kerbs. */
    public static BlockState block(Palette p, Use use, Form form, int x, int y, int z) {
        return block(p, use, form, x, y, z, 0, damp(p, 0, null, false, 99) * 0.8, 0.2);
    }

    /** Slab for the top of a wall: clay tile where roofs are tiled, else the wall's own stone. */
    public static BlockState coping(Palette p, int x, int y, int z, double damp, double wear) {
        return block(p, switch (p.tradition()) { case WET_HILLS, COAST, INLAND -> Use.TILE; default -> Use.RUBBLE; }, Form.SLAB, x, y, z, 2, damp, wear);
    }

    // ================================================================================================= mixes

    /** Per stone: base, big squared stones for the foot, a second stone in patches, mossy variant, cracked variant ("" = none). */
    private static final Map<String, String[]> MIXES = Map.ofEntries(
            Map.entry("cobblestone", new String[]{"cobblestone", "stone_brick", "andesite", "mossy_cobblestone", ""}),
            Map.entry("andesite", new String[]{"andesite", "stone_brick", "cobblestone", "mossy_cobblestone", ""}),
            Map.entry("tuff", new String[]{"tuff", "", "cobblestone", "mossy_cobblestone", ""}),
            Map.entry("cobbled_deepslate", new String[]{"cobbled_deepslate", "polished_deepslate", "deepslate_brick", "", "cracked_deepslate_brick"}),
            Map.entry("diorite", new String[]{"diorite", "polished_diorite", "", "", ""}),
            Map.entry("sandstone", new String[]{"sandstone", "smooth_sandstone", "cut_sandstone", "", ""}),
            Map.entry("red_sandstone", new String[]{"red_sandstone", "smooth_red_sandstone", "cut_red_sandstone", "", ""}),
            Map.entry("mud_brick", new String[]{"mud_brick", "", "packed_mud", "", ""}),
            Map.entry("brick", new String[]{"brick", "", "mud_brick", "", ""}),
            Map.entry("stone_brick", new String[]{"stone_brick", "", "", "mossy_stone_brick", "cracked_stone_brick"}),
            Map.entry("polished_andesite", new String[]{"polished_andesite", "", "stone_brick", "mossy_stone_brick", "cracked_stone_brick"}),
            Map.entry("tuff_brick", new String[]{"tuff_brick", "polished_tuff", "", "mossy_stone_brick", ""}),
            Map.entry("deepslate_brick", new String[]{"deepslate_brick", "polished_deepslate", "", "", "cracked_deepslate_brick"}),
            Map.entry("tile", new String[]{"brick", "", "granite", "mossy_cobblestone", ""}));

    /** The mixes, for the brightness check: every row may lie side by side. */
    static Iterable<String[]> mixes() { return MIXES.values(); }

    private static final Map<String, BlockState[][]> TABLES = new ConcurrentHashMap<>();

    private static BlockState[][] table(String stem) {
        BlockState[][] t = TABLES.get(stem);
        return t != null ? t : TABLES.computeIfAbsent(stem, s -> {
            String[] m = MIXES.getOrDefault(s, new String[]{s, "", "", "", ""});
            BlockState[][] r = new BlockState[5][4];
            for (int i = 0; i < 5; i++) for (Form f : Form.values()) r[i][f.ordinal()] = m[i].isEmpty() ? null : state(m[i], f);
            if (r[0][3] == null) r[0][3] = state(switch (s) { case "smooth_sandstone" -> "sandstone"; case "smooth_red_sandstone" -> "red_sandstone"; case "polished_andesite" -> "andesite"; case "polished_diorite" -> "diorite"; default -> "cobblestone"; }, Form.WALL);
            return r;
        });
    }

    /** A block of a stem in a form, null when the game has none. */
    static BlockState state(String stem, Form f) {
        String n = switch (f) {
            case FULL -> full(stem);
            case STAIRS -> stem + "_stairs";
            case SLAB -> stem + "_slab";
            case WALL -> stem + "_wall";
        };
        BlockState b = Palette.b(n);
        return b.isAir() ? null : b;
    }

    static String full(String stem) {
        return stem.endsWith("brick") ? stem + "s" : stem;
    }

    // ================================================================================================= noise

    /**
     * Smooth noise, evenly distributed over 0..1 at every place, with patches about {@code w} blocks wide and {@code h} high:
     * {@code patch < q} holds on the share q of all blocks.
     */
    static double patch(int x, int y, int z, int w, int h, int salt) {
        int cx = Math.floorDiv(x, w), cy = Math.floorDiv(y, h), cz = Math.floorDiv(z, w);
        double fx = ease((Math.floorMod(x, w) + 0.5) / w), fy = ease((Math.floorMod(y, h) + 0.5) / h), fz = ease((Math.floorMod(z, w) + 0.5) / w), n = 0, v = 0;
        for (int i = 0; i < 8; i++) {
            double q = ((i & 1) == 0 ? 1 - fx : fx) * ((i >> 1 & 1) == 0 ? 1 - fy : fy) * (i < 4 ? 1 - fz : fz);
            n += q * (hash(cx + (i & 1), cy + (i >> 1 & 1), cz + (i >> 2), salt) - 0.5);
            v += q * q;
        }
        // the mean of eight even numbers is nearly normal, its spread known from the weights
        double t = n / Math.sqrt(v / 12);
        return 1 / (1 + Math.exp(-1.702 * t));
    }

    private static double ease(double t) { return t * t * (3 - 2 * t); }

    static double hash(int x, int y, int z, int salt) {
        long v = x * 0x632BE59BD9B4E019L + y * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + salt * 0x165667B19E3779F9L;
        v ^= v >>> 32; v *= 0xBF58476D1CE4E5B9L; v ^= v >>> 29; v *= 0x94D049BB133111EBL; v ^= v >>> 32;
        return (v >>> 11) * 0x1.0p-53;
    }
}
