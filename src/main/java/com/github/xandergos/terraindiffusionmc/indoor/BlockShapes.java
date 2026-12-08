package com.github.xandergos.terraindiffusionmc.indoor;

import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * What a block's collision shape closes, for blocks the insulation table names no rule for (mostly other mods'
 * blocks): a framed window or a wall panel closes the face it spans, so the room's air must not flow through it; a
 * chest, a lantern or a bed leaves the cell open around it. Needs no game bootstrap (shapes and ids only).
 */
final class BlockShapes {
    private BlockShapes() {
    }

    /** Share of a face plane a shape must cover to close it (a block with a pixel of gap all round, 14/16 wide, does not). */
    static final float CLOSE = 0.9f;
    /** Below this share of the cell's volume a closing shape is a thin panel; above, a partial block (a roof piece). */
    static final float THIN = 0.4f;
    /** A floor layer at most this high (a rug) stays passable, like a carpet. */
    static final float LAYER_TOP = 3f / 16f + 1e-4f;

    /**
     * The shares of the cell's face planes a shape covers seen along x, y and z (its projections), the share of the
     * cell it fills and its height, on a 1/16 voxel grid clipped to the cell.
     */
    record Cover(float x, float y, float z, float vol, float maxY) {
        /** The larger of the two side projections. */
        float side() {
            return Math.max(x, z);
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "x %.2f y %.2f z %.2f vol %.2f", x, y, z, vol);
        }
    }

    static Cover cover(VoxelShape shape) {
        if (shape == null || shape.isEmpty()) return new Cover(0f, 0f, 0f, 0f, 0f);
        boolean[] v = new boolean[16 * 16 * 16];
        shape.forAllBoxes((x0, y0, z0, x1, y1, z1) -> {
            int i0 = lo(x0), i1 = hi(x1), j0 = lo(y0), j1 = hi(y1), k0 = lo(z0), k1 = hi(z1);
            for (int i = i0; i < i1; i++) {
                for (int j = j0; j < j1; j++) {
                    for (int k = k0; k < k1; k++) v[(i * 16 + j) * 16 + k] = true;
                }
            }
        });
        boolean[] px = new boolean[256], py = new boolean[256], pz = new boolean[256];
        int vol = 0, top = 0;
        for (int i = 0; i < 16; i++) {
            for (int j = 0; j < 16; j++) {
                for (int k = 0; k < 16; k++) {
                    if (!v[(i * 16 + j) * 16 + k]) continue;
                    vol++;
                    px[j * 16 + k] = true;
                    py[i * 16 + k] = true;
                    pz[i * 16 + j] = true;
                    top = Math.max(top, j + 1);
                }
            }
        }
        return new Cover(count(px) / 256f, count(py) / 256f, count(pz) / 256f, vol / 4096f, top / 16f);
    }

    /** First voxel a box edge reaches (a box thinner than a voxel still marks the one it lies in). */
    private static int lo(double a) {
        return Math.max(0, Math.min(16, (int) Math.floor(a * 16.0 + 1e-4)));
    }

    private static int hi(double a) {
        return Math.max(0, Math.min(16, (int) Math.ceil(a * 16.0 - 1e-4)));
    }

    private static int count(boolean[] b) {
        int n = 0;
        for (boolean x : b) if (x) n++;
        return n;
    }

    /** What an unlisted non-full block is to the room's air. */
    enum Kind {
        /** A small thing (a chest, a lantern, a bed, furniture): the air goes around it, passable. */
        OPEN,
        /** A thin layer on the floor (a rug): passable, adds to the floor's resistance like a carpet. */
        LAYER,
        /** A window or pane (glass in its name, or a glass class): a barrier that lets the sun in. */
        GLASS,
        /** Bars, a grate, a fence or a railing: a barrier that leaks a lot. */
        BARS,
        /** A thin panel closing a face (a wall panel, a closed shutter, siding): a barrier. */
        PANEL,
        /** A partial block closing a face (a roof piece, a slab or stair-like block): a barrier. */
        PART
    }

    /**
     * Classifies an unlisted non-full block state by its shape and id.
     *
     * @param path         the id's path (after the namespace)
     * @param vanilla      a Minecraft block: always passable here. The game's windows, walls, floors and roofs (panes,
     *                     bars, doors, trapdoors, gates, fences, walls, slabs, stairs) have rules of their own; what is
     *                     left is furniture and plants (beds, shelves, bells, pots, campfires, enchanting tables), as
     *                     before
     * @param exempt       a ladder, scaffolding, a bed or a carpet by type: always passable
     * @param glassy       glass, a window or a pane by id or by class
     * @param blockCloses  whether some state of the block closes a face (a pane's post alone still belongs to a window)
     */
    static Kind classify(Cover c, String path, boolean vanilla, boolean exempt, boolean glassy, BooleanSupplier blockCloses) {
        if (vanilla || exempt || furnitureName(path)) return Kind.OPEN;
        boolean side = c.side() >= CLOSE;
        boolean top = c.y >= CLOSE;
        if (glassy && (side || top || blockCloses.getAsBoolean())) return Kind.GLASS;
        if (!side && !top) return Kind.OPEN;
        if (!side && (has(path, CARPET) || c.maxY <= LAYER_TOP)) return Kind.LAYER;
        if (has(path, BARS)) return Kind.BARS;
        return c.vol < THIN ? Kind.PANEL : Kind.PART;
    }

    /** Whether a shape closes a face for {@link #classify}. */
    static boolean closes(Cover c) {
        return c.side() >= CLOSE || c.y >= CLOSE;
    }

    // ------------------------------------------------------------------
    // Names: whole words of the id's path (oak_window_pane: oak, window, pane)
    // ------------------------------------------------------------------

    private static final Set<String> FURNITURE = Set.of("bed", "beds", "table", "tables", "desk", "chair", "chairs",
            "stool", "bench", "sofa", "couch", "ottoman", "cushion", "pillow", "lamp", "lantern", "candle", "candles",
            "jar", "jars", "cup", "mug", "bottle", "vase", "sign", "banner", "ladder", "rope", "scaffolding",
            "statue", "plush");
    private static final Set<String> CARPET = Set.of("carpet", "rug", "mat", "doormat");
    private static final Set<String> BARS = Set.of("bars", "grate", "grates", "grill", "grille", "mesh", "lattice",
            "railing", "railings", "fence", "balustrade", "trellis");
    private static final Set<String> METAL = Set.of("iron", "copper", "gold", "golden", "steel", "metal", "aluminum",
            "aluminium", "brass", "bronze", "tin", "zinc", "netherite", "silver");
    static final Set<String> DOOR = Set.of("door", "doors", "shutter", "shutters");
    static final Set<String> TRAPDOOR = Set.of("trapdoor", "trapdoors", "hatch");
    static final Set<String> GATE = Set.of("gate", "gates");

    static boolean furnitureName(String path) {
        return has(path, FURNITURE);
    }

    static boolean glassName(String path) {
        return path.contains("glass") || path.contains("window") || has(path, Set.of("pane", "panes"));
    }

    static boolean metalName(String path) {
        return has(path, METAL);
    }

    static boolean tinted(String path) {
        return has(path, Set.of("tinted"));
    }

    static boolean has(String path, Set<String> words) {
        int start = 0, n = path.length();
        for (int i = 0; i <= n; i++) {
            if (i == n || path.charAt(i) == '_' || path.charAt(i) == '/' || path.charAt(i) == '.') {
                if (i > start && words.contains(path.substring(start, i))) return true;
                start = i + 1;
            }
        }
        return false;
    }
}
