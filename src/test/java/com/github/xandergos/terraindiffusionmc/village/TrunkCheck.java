package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingCatalogue;
import com.github.xandergos.terraindiffusionmc.village.building.BuildingSite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Looks for trunks that stand in the way in a finished plan, without asking the code that plants: nearer than 2.4 blocks to the
 * middle line of a way that wagons use; two with less than four free blocks between them where wagons pass, less than three on
 * other ways and squares; on the paving before a front door; and on the line that people walk. Part of {@link GrowthCheck}.
 */
final class TrunkCheck {
    private TrunkCheck() {
    }

    private record Line(double[] x, double[] z, boolean wagons, boolean walked) {
        double off(double px, double pz) {
            double d = Double.MAX_VALUE;
            for (int i = 0; i + 1 < x.length; i++) d = Math.min(d, java.awt.geom.Line2D.ptSegDist(x[i], z[i], x[i + 1], z[i + 1], px, pz));
            return d;
        }

        boolean between(Trunk a, Trunk b) {
            for (int i = 0; i + 1 < x.length; i++) if (java.awt.geom.Line2D.linesIntersect(x[i], z[i], x[i + 1], z[i + 1], a.x, a.z, b.x, b.z)) return true;
            return false;
        }
    }

    /** The middle of a trunk, how many blocks it is wide, and whether it stands on paving. */
    private record Trunk(double x, double z, int wide, boolean paved) {
    }

    static int trunks, paved;
    static String found = "", missed = "";
    private static final int RULES = 5;
    private static final int[] FOUND = new int[RULES];

    /** Looks at a place, and whether one trunk put wrongly into it by hand is seen, for each of the rules. */
    static void look(SettlementPlan p) {
        List<Line> ways = ways(p);
        List<Trunk> all = trunks(p);
        StringBuilder where = new StringBuilder();
        int[] n = count(p, ways, all, where);
        for (int i = 0; i < RULES; i++) FOUND[i] += n[i];
        trunks += all.size();
        for (Trunk t : all) if (t.paved) paved++;
        if (found.length() < 1200) found += where;
        for (int i = 0; i < RULES; i++) if (!planted(p, ways, all, n, i)) missed += " " + i;
    }

    static boolean report() {
        boolean good = FOUND[0] + FOUND[1] + FOUND[2] + FOUND[3] + FOUND[4] == 0 && missed.isEmpty() && paved > 0;
        System.out.println((good ? "PASS " : "FAIL ") + "of " + trunks + " trunks, " + paved + " in the paving, " + FOUND[0] + " stand nearer than 2.4 to the middle of a way for wagons, " + FOUND[4] + " on the line of a way for people and " + FOUND[3] + " before a front door; "
                + FOUND[1] + " pairs leave wagons less than four blocks, " + FOUND[2] + " people less than three" + found + (missed.isEmpty() ? "; one of each put there by hand is seen" : "; put there by hand and NOT seen, rules" + missed));
        return good;
    }

    private static List<Line> ways(SettlementPlan p) {
        Map<Long, Integer> of = new HashMap<>();
        for (RoadNetwork.PlacedLink k : RoadNetwork.linksOf(p.settlement)) of.put(k.l().key, k.l().cls);
        List<Line> all = new ArrayList<>();
        for (SettlementPlan.Street q : p.streets) all.add(new Line(q.xs(), q.zs(), q.rank() == 0 || q.link() != 0 && of.getOrDefault(q.link(), 0) <= RoadNetwork.ROAD, q.rank() > 0));
        return all;
    }

    private static List<Trunk> trunks(SettlementPlan p) {
        List<Trunk> all = new ArrayList<>();
        try {
            var parts = p.work.getClass().getDeclaredField("parts");
            parts.setAccessible(true);
            for (Object part : ((Map<?, ?>) parts.get(p.work)).values()) {
                var trees = part.getClass().getDeclaredField("trees");
                trees.setAccessible(true);
                for (KeptTree k : (KeptTree[]) trees.get(part)) {
                    if (k.p.use() == Things.Use.WALL) continue;   // (trained against a wall)
                    byte on = p.kindAt(k.p.x(), k.p.z());
                    int wide = k.p.thick() ? 2 : 1;
                    all.add(new Trunk(k.p.x() + wide / 2.0, k.p.z() + wide / 2.0, wide, Layout.walk(on)));
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return all;
    }

    /** Near wagons, pairs over a way for wagons, pairs over another way or both on paving, before a door, on the line of a way for people. */
    private static int[] count(SettlementPlan p, List<Line> ways, List<Trunk> all, StringBuilder where) {
        int[] n = new int[RULES];
        for (int i = 0; i < all.size(); i++) {
            Trunk a = all.get(i);
            for (Line q : ways) {
                if (!q.walked || q.wagons || q.off(a.x, a.z) - (a.wide - 1) / 2.0 >= 1) continue;
                n[4]++;
                where.append(String.format(Locale.ROOT, " [%.1f %.1f on the line of a way]", a.x, a.z));
                break;
            }
            for (Line q : ways) {
                double d = q.wagons ? q.off(a.x, a.z) - (a.wide - 1) / 2.0 : 9;
                if (d >= 2.4) continue;
                n[0]++;
                where.append(String.format(Locale.ROOT, " [%.1f %.1f is %.2f from the middle]", a.x, a.z, d));
                break;
            }
            for (int j = i + 1; j < all.size(); j++) {
                Trunk b = all.get(j);
                double gap = Math.hypot(a.x - b.x, a.z - b.z) - (a.wide + b.wide) / 2.0;
                if (gap >= 4) continue;
                boolean wagons = false, way = a.paved && b.paved;
                for (Line q : ways) if (q.between(a, b)) {
                    way = true;
                    wagons |= q.wagons;
                }
                if (!wagons && (!way || gap >= 3)) continue;
                n[wagons ? 1 : 2]++;
                where.append(String.format(Locale.ROOT, " [%.1f free between %.1f %.1f and %.1f %.1f]", gap, a.x, a.z, b.x, b.z));
            }
        }
        for (BuildingSite b : p.buildings) for (int[] d : BuildingCatalogue.doors(b)) if (d[2] == BuildingCatalogue.DOOR_FRONT)
            for (Trunk t : all) {
                if (!t.paved) continue;
                double x = t.x - 0.5 - b.worldX(d[0], d[1]), z = t.z - 0.5 - b.worldZ(d[0], d[1]);
                int fx = b.facing().getStepX(), fz = b.facing().getStepZ();
                double ahead = x * fx + z * fz;
                if (ahead <= 0 || ahead >= 5 || Math.abs(x * fz - z * fx) >= 1.1) continue;
                n[3]++;
                where.append(String.format(Locale.ROOT, " [%.1f %.1f before a door of a %s]", t.x, t.z, b.type()));
            }
        return n;
    }

    /** Whether the count of one rule rises by just one when a trunk or a pair that breaks it is put somewhere into the place. */
    private static boolean planted(SettlementPlan p, List<Line> ways, List<Trunk> all, int[] was, int rule) {
        if (rule == 3) {
            for (BuildingSite b : p.buildings) for (int[] d : BuildingCatalogue.doors(b)) if (d[2] == BuildingCatalogue.DOOR_FRONT
                    && seen(p, ways, all, was, rule, b.worldX(d[0], d[1]) + 0.5 + 3 * b.facing().getStepX(), b.worldZ(d[0], d[1]) + 0.5 + 3 * b.facing().getStepZ())) return true;
            return false;
        }
        double[] off = rule == 4 ? new double[]{0.6} : rule == 0 ? new double[]{2.3} : rule == 1 ? new double[]{2.45, -2.45} : new double[]{1.9, -1.9};
        for (Line q : ways) {
            if (q.wagons != rule < 2 || rule == 4 && !q.walked) continue;
            for (int i = 3; i + 4 < q.x.length; i++) {
                double h = Math.atan2(q.z[i + 1] - q.z[i], q.x[i + 1] - q.x[i]), mx = (q.x[i] + q.x[i + 1]) / 2, mz = (q.z[i] + q.z[i + 1]) / 2;
                double[] at = new double[2 * off.length];
                for (int k = 0; k < off.length; k++) {
                    at[2 * k] = mx - Math.sin(h) * off[k];
                    at[2 * k + 1] = mz + Math.cos(h) * off[k];
                }
                if (seen(p, ways, all, was, rule, at)) return true;
            }
        }
        return false;
    }

    private static boolean seen(SettlementPlan p, List<Line> ways, List<Trunk> all, int[] was, int rule, double... at) {
        List<Trunk> more = new ArrayList<>(all);
        for (int k = 0; k < at.length; k += 2) more.add(new Trunk(at[k], at[k + 1], 1, true));
        int[] n = count(p, ways, more, new StringBuilder());
        for (int i = 0; i < RULES; i++) if (n[i] != was[i] + (i == rule ? 1 : 0)) return false;
        return true;
    }
}
