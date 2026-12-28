package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.trees.LivingTreePlacer;
import com.github.xandergos.terraindiffusionmc.trees.LivingTrees;
import com.github.xandergos.terraindiffusionmc.trees.TreeLife;
import com.github.xandergos.terraindiffusionmc.trees.TreeRecord;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;

/**
 * Grows the trees that people keep. Species and form follow from what a tree is there for: limes and planes on squares
 * and streets are cut back to heads every few winters (pollards), avenues and hedges have uncut ones, orchards low round
 * crowns on a short clear stem, and by the water stands a willow. An old tree is as large as its place allows.
 */
final class KeptTrees {
    private KeptTrees() {
    }

    /** What stands at a place: height now and full-grown, years behind it, and whether its trunk is that of an old cut-back tree. */
    record Choice(String species, TreeForm form, float full, float height, float years, boolean stout) {
        float radius() {
            return Math.max(1f, form.crown(height, form.radiusOpen));
        }
    }

    private static final int[][] WAYS = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};

    /** Species and form of a kind; in a village, trees that are not old are cut back to heads. */
    private static String[] kind(Things.Tree kind, boolean heads) {
        return switch (kind) {
            case PLANE -> new String[]{"platanus", heads ? "plane_pollard" : "plane"};
            case LINDEN -> new String[]{"tilia", heads ? "linden_pollard" : "linden"};
            case WILLOW -> new String[]{"salix", heads ? "willow_pollard" : "willow"};
            case OAK -> new String[]{"quercus", "oak"};
            case WALNUT -> new String[]{"juglans", "walnut"};
            case CHESTNUT -> new String[]{"castanea", "chestnut"};
            case POPLAR -> new String[]{"populus_italica", "lombardy_poplar"};
            case CYPRESS -> new String[]{"cupressus_sempervirens", "med_cypress"};
            case OLIVE -> new String[]{"olea", "olive"};
            case BIRCH -> new String[]{"betula", "birch"};
            case PINE -> new String[]{"pinus_sylvestris", "pine"};
            case STONE_PINE -> new String[]{"pinus_pinea", "stone_pine"};
            case ACACIA -> new String[]{"vachellia", "acacia"};
            case PALM -> new String[]{"phoenix", "date_palm"};
            case COCONUT -> new String[]{"cocos", "palm"};
            case SHADE -> new String[]{"semi_evergreen", "teak"};
            case PEAR -> new String[]{"pyrus", "pear"};
            case CHERRY -> new String[]{"prunus", "cherry"};
            case ALMOND -> new String[]{"prunus_dulcis", "almond"};
            case ORANGE -> new String[]{"citrus", "orange"};
            case MULBERRY -> new String[]{"morus", "mulberry"};
            case FIG -> new String[]{"ficus_carica", "fig_tree"};
            case HAZEL -> new String[]{"corylus", "shrub_hazel"};
            default -> new String[]{"malus", "apple"};
        };
    }

    private static String[] kind(KeptTree k) {
        Things.Planting p = k.p;
        boolean heads = !p.old() && (p.use() == Things.Use.SQUARE || p.use() == Things.Use.STREET || p.use() == Things.Use.YARD);
        if (k.pit && !p.old()) {
            String form = street(p.kind());
            if (form != null) return new String[]{kind(p.kind(), true)[0], form};
        }
        if (k.water && !k.pit && !p.old() && p.use() != Things.Use.ORCHARD && p.use() != Things.Use.AVENUE && SettlementIndex.unit(SettlementIndex.mix(p.seed(), 71, 5)) < 0.6)
            switch (p.kind()) {
                case PLANE, LINDEN, OAK, WALNUT, CHESTNUT, POPLAR, BIRCH, APPLE, PEAR, CHERRY -> {
                    return kind(Things.Tree.WILLOW, heads);
                }
                default -> {
                }
            }
        return kind(p.kind(), heads);
    }

    /** The form of a kind that is trained up beside the wheels, null: it grows high enough as it is, or never does. */
    private static String street(Things.Tree k) {
        return switch (k) {
            case LINDEN -> "linden_street";
            case PLANE -> "plane_street";
            case CHERRY -> "cherry_street";
            case PEAR -> "pear_street";
            case MULBERRY -> "mulberry_street";
            case ACACIA -> "acacia_street";
            default -> null;
        };
    }

    /** Trees that can stand for each other. */
    private static final Things.Tree[][] LIKE = {
            {Things.Tree.APPLE, Things.Tree.PEAR, Things.Tree.CHERRY, Things.Tree.MULBERRY, Things.Tree.ALMOND, Things.Tree.FIG, Things.Tree.ORANGE, Things.Tree.HAZEL, Things.Tree.OLIVE, Things.Tree.FRUIT},
            {Things.Tree.POPLAR, Things.Tree.CYPRESS, Things.Tree.PINE, Things.Tree.STONE_PINE, Things.Tree.BIRCH, Things.Tree.PALM, Things.Tree.COCONUT},
            {Things.Tree.LINDEN, Things.Tree.PLANE, Things.Tree.OAK, Things.Tree.WALNUT, Things.Tree.CHESTNUT, Things.Tree.BIRCH, Things.Tree.ACACIA, Things.Tree.SHADE}};

    /** The kind itself where it stands the climate ({@link SiteClimate#at}), else its likest that does; NONE: no such tree lives there. */
    static Things.Tree suited(Things.Tree k, float[] climate) {
        if (climate == null || k == Things.Tree.NONE || stands(k, climate) >= 0.25f) return k;
        float best = 0.05f;
        Things.Tree to = Things.Tree.NONE;
        for (Things.Tree[] like : LIKE) {
            if (like != LIKE[2] && !java.util.Arrays.asList(like).contains(k)) continue;
            for (Things.Tree o : like) {
                float v = stands(o, climate);
                if (v > best) {
                    best = v;
                    to = o;
                }
            }
            break;
        }
        return to;
    }

    /** How high the tallest of a kind get in the paving of a street. */
    static float tallest(Things.Tree k) {
        String form = street(k);
        return TreeForm.get(form != null ? form : kind(k, true)[1]).hHi;
    }

    static float stands(Things.Tree k, float[] climate) {
        FloraCatalogue.Species s = FloraCatalogue.get().byId(kind(k, false)[0]);
        return s == null ? 0f : s.tended(climate[1], climate[2], climate[3]);
    }

    static Choice choose(KeptTree k) {
        Choice c = k.choice;
        if (c != null) return c;
        Things.Planting p = k.p;
        String[] n = kind(k);
        TreeForm f = TreeForm.get(n[1]);
        double u = SettlementIndex.unit(SettlementIndex.mix(p.seed(), 72, 5)), v = SettlementIndex.unit(SettlementIndex.mix(p.seed(), 73, 5));
        float full = (float) (p.old() ? f.hHi : f.hLo + (f.hHi - f.hLo) * u);
        // trees among fields and houses are cut for wood before they get as big as in the wild
        if (p.use() != Things.Use.WOOD) full = Math.min(full, p.old() ? 22f : 14f + 4f * (float) v);
        // the free way to each side, up to the first column where no bough may be
        float sum = 0, least = KeptTree.R;
        for (int[] w : WAYS) {
            float len = w[0] != 0 && w[1] != 0 ? 1.414f : 1f, d = 0;
            while (d + len <= KeptTree.R && k.low[KeptTree.i(Math.round((d + len) / len) * w[0], Math.round((d + len) / len) * w[1])] != KeptTree.NEVER) d += len;
            sum += d;
            least = Math.min(least, d);
        }
        float wide = Math.min(sum / 8, least + 2f) + 0.6f, lowest = Math.min(full, k.pit ? 9.5f : p.clear() + (p.old() ? 5f : 2.6f));
        while (full > lowest && f.crown(full, f.radiusOpen) > wide) full = Math.max(lowest, full * 0.95f);
        boolean stout = p.old() && full < 0.8f * f.hLo && f.arch == TreeForm.Arch.SPREADING;
        if (p.use() == Things.Use.ORCHARD && !palm(p.kind())) full = Math.min(full, ORCHARD_TOP - 0.5f);
        // trained against a wall: as high as the eaves let it, never long in the stem
        if (p.use() == Things.Use.WALL) full = Math.min(p.room() - 0.6f, 3.3f + 1.4f * (float) u);
        float height = full, years;
        if (p.age() == Things.Age.YOUNG) {
            height = Math.max(Math.min(full, k.pit ? 8.5f : 2.5f), full * (float) (0.4 + 0.25 * v));
            years = TreeLife.yearsAt(f, height, full);
        } else if (p.old()) years = Math.max(f.years * 1.2f, f.life * (float) (0.3 + 0.12 * v));
        else years = Math.min(0.5f * f.life, f.years * (float) (1.05 + 0.5 * v));
        return k.choice = new Choice(n[0], f, full, height, years, stout);
    }

    private static final ThreadLocal<LivingTreePlacer.Plan> PLAN = ThreadLocal.withInitial(LivingTreePlacer.Plan::new);
    private static final ThreadLocal<Neighbours> OTHERS = ThreadLocal.withInitial(Neighbours::new);

    /** How high the fruit trees of an orchard get at the most, so that ladders reach. */
    static final int ORCHARD_TOP = 7;

    private static boolean palm(Things.Tree k) {
        return k == Things.Tree.PALM || k == Things.Tree.COCONUT || k == Things.Tree.ACACIA;
    }

    /** Whether two trees, {@code d} blocks apart, can touch. */
    static boolean touch(KeptTree a, KeptTree b, double d) {
        return d < choose(a).radius() + choose(b).radius() + 3;
    }

    /**
     * How high the air of each column belongs to another kept tree: to the one whose trunk is nearer in terms of its own
     * reach. Both trees draw the same border, so no bough grows through another and it does not matter which stands first.
     */
    private static byte[] theirs(KeptTree k) {
        if (k.near.length == 0) return null;
        final int R = KeptTree.R;
        byte[] to = new byte[KeptTree.W * KeptTree.W];
        java.util.Arrays.fill(to, Byte.MIN_VALUE);
        float r = choose(k).radius();
        for (KeptTree.Near n : k.near) {
            Choice o = choose(n.tree());
            float mine = r * r, his = o.radius() * o.radius();
            boolean first = n.dx() < 0 || n.dx() == 0 && n.dz() < 0;
            int up = Math.max(-100, Math.min(100, n.dy() + (int) Math.ceil(o.height) + 2));
            for (int z = -R; z <= R; z++)
                for (int x = -R; x <= R; x++) {
                    int ex = x - n.dx(), ez = z - n.dz();
                    float a = (x * x + z * z) * his, b = (ex * ex + ez * ez) * mine;
                    if ((b < a || b == a && first) && to[KeptTree.i(x, z)] < up) to[KeptTree.i(x, z)] = (byte) up;
                }
        }
        return to;
    }

    /** Where the tree may not grow: near walls, over ways, under paving. */
    static LivingTreePlacer.Limits limits(KeptTree k) {
        // the windows of the floor above; the trees of an orchard stay below the boughs of the hedge
        int top = k.p.use() == Things.Use.WALL ? k.p.room() : k.p.use() == Things.Use.ORCHARD && !palm(k.p.kind()) ? ORCHARD_TOP : Integer.MAX_VALUE;
        // the trunk and the feet of the limbs stand in the clear way under the crown, but not in a street, where carts pass close by
        boolean feet = !k.pit;
        byte[] theirs = theirs(k);
        return new LivingTreePlacer.Limits() {
            @Override
            public boolean open(int x, int y, int z, boolean wood) {
                if (!KeptTree.in(x, z) || y >= top || theirs != null && y <= theirs[KeptTree.i(x, z)]) return false;
                int l = k.low[KeptTree.i(x, z)];
                return y >= l || feet && wood && l != KeptTree.NEVER && (y == l - 1 || Math.abs(x) <= 1 && Math.abs(z) <= 1) || x == 0 && z == 0;
            }

            @Override
            public boolean soil(int x, int z) {
                return KeptTree.in(x, z) && k.soil[KeptTree.i(x, z)];
            }
        };
    }

    /** Grows a tree whose foot is in the chunk at (cx, cz) (blocks); it reaches into the chunks round it. */
    static boolean place(LevelAccessor level, KeptTree k, int cx, int cz) {
        Things.Planting p = k.p;
        Choice c = choose(k);
        Neighbours others = OTHERS.get();
        others.begin(c.height, c.radius());
        for (KeptTree.Near n : k.near) {
            Choice o = choose(n.tree());
            if (o.height >= 0.35f * c.height) others.add(n.dx(), n.dz(), n.dy(), o.height, o.radius(), o.height * o.form.baseForest);
        }
        LivingTreePlacer.Plan plan = PLAN.get();
        plan.reset();
        plan.form = c.form;
        plan.seed = p.seed();
        plan.foot = new BlockPos(p.x(), p.y(), p.z());
        plan.height = c.height;
        plan.girth = c.stout ? TreeGrowth.stout(c.form, c.full) : 1f;
        plan.ground = (x, z) -> {
            int dx = x - p.x(), dz = z - p.z();
            return KeptTree.in(dx, dz) ? p.y() + k.ground[KeptTree.i(dx, dz)] : p.y();
        };
        plan.limits = limits(k);
        plan.minX = cx - 16;
        plan.minZ = cz - 16;
        plan.maxX = cx + 31;
        plan.maxZ = cz + 31;
        if (!LivingTreePlacer.place(level, plan, others)) return false;
        LivingTrees.add(level, plan.foot, c.species, c.form, p.seed(), c.years, c.full, c.height, TreeRecord.KEPT | (c.stout ? TreeRecord.STOUT : 0));
        return true;
    }
}
