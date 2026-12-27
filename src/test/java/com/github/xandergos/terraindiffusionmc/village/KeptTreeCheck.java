package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.trees.LivingTreePlacer;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

/**
 * Self-checking test of the trees that people keep (run its main): every kind has a species and a form, the kinds of each
 * climate live there, trees fit the room between walls, and an old one is as large as its place lets it be.
 */
public class KeptTreeCheck {
    private static int fails;

    private static void check(boolean ok, String what) {
        if (!ok) fails++;
        System.out.println((ok ? "PASS " : "FAIL ") + what);
    }

    /** {name, annual mean, swing, rain}. */
    private static final Object[][] CLIMATES = {
            {"taiga", 0f, 16f, 550f}, {"cold coast", 4f, 7f, 900f}, {"Baltic", 7f, 10f, 650f}, {"Bohemia", 9f, 10f, 600f}, {"Black Sea hills", 13f, 8f, 1900f}, {"steppe", 9.5f, 14f, 420f},
            {"Adriatic", 15f, 9f, 850f}, {"Andalusia", 18f, 8f, 550f}, {"oasis", 23f, 9f, 60f}, {"savanna", 25f, 3f, 900f}, {"rainforest", 26.5f, 1.5f, 2600f}};

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        GrowthCheck.tags();
        List<String> none = new ArrayList<>();
        for (Things.Tree k : Things.Tree.values()) {
            if (k == Things.Tree.NONE) continue;
            for (Things.Age age : Things.Age.values())
                for (Things.Use use : Things.Use.values()) {
                    KeptTree t = open(k, age, use, 5, 1);
                    KeptTrees.Choice c = KeptTrees.choose(t);
                    if (FloraCatalogue.get().byId(c.species()) == null || c.form() == null) none.add(k + " " + age + " " + use);
                }
        }
        check(none.isEmpty(), "every kind has a species and a form " + none);

        for (Object[] c : CLIMATES) {
            float[] clim = {100, (float) c[1], (float) c[2], (float) c[3], 0};
            Set<String> lives = new TreeSet<>(), dies = new TreeSet<>();
            boolean broad = false;
            for (Things.Tree k : EnumSet.complementOf(EnumSet.of(Things.Tree.NONE))) {
                Things.Tree s = KeptTrees.suited(k, clim);
                if (s == k) lives.add(k.name().toLowerCase());
                else dies.add(k.name().toLowerCase() + ">" + s.name().toLowerCase());
                broad |= s != Things.Tree.NONE;
            }
            System.out.println("  " + c[0] + ": " + lives + "\n      " + dies);
            check(broad, "some tree lives in " + c[0]);
        }
        float[] oasis = {100, 23f, 9f, 60f, 0}, taiga = {100, 0f, 16f, 550f, 0}, wood = {100, 26.5f, 1.5f, 2600f, 0};
        check(KeptTrees.suited(Things.Tree.PALM, oasis) == Things.Tree.PALM, "date palms in the oasis");
        check(KeptTrees.suited(Things.Tree.PLANE, taiga) != Things.Tree.PLANE && KeptTrees.suited(Things.Tree.ORANGE, taiga) != Things.Tree.ORANGE, "no planes and oranges in the taiga");
        check(KeptTrees.suited(Things.Tree.APPLE, wood) != Things.Tree.APPLE, "no apples in the rainforest");

        // trees between walls
        Random r = new Random(5);
        TreeGrowth g = new TreeGrowth();
        int n = 0, bad = 0, small = 0;
        for (Things.Tree k : new Things.Tree[]{Things.Tree.PLANE, Things.Tree.LINDEN, Things.Tree.OAK, Things.Tree.WALNUT, Things.Tree.WILLOW, Things.Tree.APPLE, Things.Tree.PEAR, Things.Tree.POPLAR, Things.Tree.CYPRESS})
            for (int i = 0; i < 12; i++) {
                int room = 3 + r.nextInt(8);
                KeptTree t = open(k, i % 2 == 0 ? Things.Age.OLD : Things.Age.GROWN, i % 3 == 0 ? Things.Use.STREET : Things.Use.SQUARE, room, i * 77L + 3);
                KeptTrees.Choice c = KeptTrees.choose(t);
                KeptTree wide = open(k, t.p.age(), t.p.use(), 12, t.p.seed());
                if (c.full() > KeptTrees.choose(wide).full() + 0.01f) small++;
                LivingTreePlacer.Limits lim = KeptTrees.limits(t);
                g.begin(c.form(), t.p.seed(), new TreeGrowth.Site() {
                    @Override
                    public boolean free(int x, int y, int z) {
                        return y >= 0 && (lim.open(x, y, z, false) || Math.abs(x) + Math.abs(z) == 0);
                    }

                    @Override
                    public float light(int x, int y, int z) {
                        return 1f;
                    }

                    @Override
                    public int ground(int x, int z) {
                        return 0;
                    }
                }, new float[8], 0, 0);
                g.growTo(c.height());
                g.finish();
                n++;
                for (int q = 0; q < g.leavesCount; q++) {
                    if (Math.max(Math.abs(g.lx[q]), Math.abs(g.lz[q])) > room) {
                        bad++;
                        break;
                    }
                }
            }
        check(bad == 0, "crowns stay between the walls: " + bad + " of " + n + " do not");
        check(small == 0, "more room, no smaller tree: " + small + " of " + n);
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Level ground with walls {@code room} blocks off on all sides. */
    private static KeptTree open(Things.Tree k, Things.Age age, Things.Use use, int room, long seed) {
        KeptTree t = new KeptTree(new Things.Planting(0, 64, 0, k, age, use, room, 3, seed));
        for (int z = -KeptTree.R; z <= KeptTree.R; z++)
            for (int x = -KeptTree.R; x <= KeptTree.R; x++) {
                t.column(x, z, 64, 3, true);
                if (Math.max(Math.abs(x), Math.abs(z)) > room) t.low[KeptTree.i(x, z)] = KeptTree.NEVER;
            }
        return t;
    }
}
