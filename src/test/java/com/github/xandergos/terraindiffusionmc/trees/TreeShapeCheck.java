package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import com.github.xandergos.terraindiffusionmc.trees.core.StandingTree;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeGrowth;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Self-checking test of the shapes of all living trees (run its main; optional arguments: trees per form, and a part of the names of the forms to look at; -Dfrom=6 goes on where a run with six ended). Every form is grown
 * young and old, in the open and in company, and has to keep these rules:
 * wood hangs on wood, leaves hang on something, no limb or stem ends bare, no arm of a forked tree without its rosette, no single leaf
 * on top of a crown, no block of leaves by itself, no daylight through the middle of a crown wider than one block, no layer without leaves inside a small one.
 * Wood reaches the ground on slopes as well. And the same seed gives the same tree, whatever was grown before with the same instance: chunks come in any order, and a tree
 * that grows is drawn up anew at each step.
 */
public class TreeShapeCheck {
    private static final int R = 24, S = 2 * R + 1, LOW = 8, H = 98;
    private static final byte[] CELLS = new byte[S * S * H];
    private static final String[] RULES = {"loose wood", "loose leaves", "bare ends", "arms without a rosette", "single leaves on top", "holes", "gaps in the crown", "boughs that end in the air", "blocks of leaves by themselves"};
    /** How many of a thousand trees may break a rule: the last ones come from leaves that are too far from the wood to live. */
    private static final double[] ALLOWED = {0, 0, 2, 2, 6, 6, 2, 0, 2};

    private static final float[] SIZES = {0.35f, 0.7f, 1f};
    private static int tips, airy, ends, inStreet, plates;

    private static final TreeGrowth.Site STREET = new TreeGrowth.Site() {
        @Override
        public boolean free(int x, int y, int z) {
            return (x | z) == 0 || y >= ground(x, z) && x < 6 && (z < 2 || y >= 5);
        }

        @Override
        public float light(int x, int y, int z) {
            return 1f;
        }

        @Override
        public int ground(int x, int z) {
            return 0;
        }
    };

    /** How far the end of a bough, where it is drawn, is from the nearest leaf (blocks; 9: none within two). */
    private static double fromLeaf(int x, int y, int z, int dir) {
        double m = Math.max(Math.abs(Dirs.DX[dir]), Math.max(Math.abs(Dirs.DY[dir]), Math.abs(Dirs.DZ[dir]))) * 2;
        double tx = 0.5 - Dirs.DX[dir] / m, ty = 0.5 - Dirs.DY[dir] / m, tz = 0.5 - Dirs.DZ[dir] / m, best = 81;
        for (int k = 0; k < 125; k++) {
            int dx = k % 5 - 2, dy = k / 25 - 2, dz = k / 5 % 5 - 2;
            if (at(x + dx, y + dy, z + dz) != 1) continue;
            double a = Math.max(0, Math.max(dx - tx, tx - dx - 1)), b = Math.max(0, Math.max(dy - ty, ty - dy - 1)), c = Math.max(0, Math.max(dz - tz, tz - dz - 1));
            best = Math.min(best, a * a + b * b + c * c);
        }
        return Math.sqrt(best);
    }

    public static void main(String[] args) {
        int seeds = args.length > 0 ? Integer.parseInt(args[0]) : 12, from = Integer.getInteger("from", 0), trees = 0, fails = 0;
        String only = args.length > 1 ? args[1] : "";
        int[] sum = new int[RULES.length];
        TreeGrowth g = new TreeGrowth();
        float[] room = new float[8];
        for (TreeForm f : TreeForm.all().values()) {
            if (f.arch == TreeForm.Arch.PALM || f.arch == TreeForm.Arch.CACTUS || !f.id.contains(only)) continue;
            int[] bad = new int[RULES.length], air = new int[2 * SIZES.length];
            for (int s = from; s < from + seeds; s++) {
                Arrays.fill(room, s * 37 % 11 / 14f);
                for (int k = 0; k < 2 * SIZES.length; k++) {
                    // the second half: beside a street, whose air stays free up to five blocks and which ends at a wall
                    boolean street = k >= SIZES.length;
                    g.begin(f, s * 7919L + 13, street ? STREET : TreeGrowth.OPEN, room, 0, 0);
                    g.growTo(f.heightMid() * SIZES[k % SIZES.length]);
                    g.finish();
                    if (!street) trees++;
                    int before = bad[7];
                    check(f, g, street ? new int[bad.length] : bad);
                    air[k] += street ? airy : bad[7] - before;
                    ends += tips;
                }
            }
            inStreet += air[3] + air[4] + air[5];
            if (Arrays.stream(air).sum() > 0) System.out.println("  " + f.id + ", boughs that end in the air when young, half grown and old: " + air[0] + " " + air[1] + " " + air[2] + "; beside a street " + air[3] + " " + air[4] + " " + air[5]);
            Map<String, Integer> said = new TreeMap<>();
            for (int i = 0; i < bad.length; i++) {
                sum[i] += bad[i];
                if (bad[i] > 0) said.put(RULES[i], bad[i]);
            }
            if (!said.isEmpty()) System.out.println("  " + f.id + " " + said);
        }
        for (int i = 0; i < RULES.length; i++) {
            boolean ok = sum[i] * 1000.0 <= ALLOWED[i] * trees;
            if (!ok) fails++;
            System.out.println((ok ? "PASS " : "FAIL ") + RULES[i] + ": " + sum[i] + " in " + trees + " trees");
        }
        System.out.println((inStreet == 0 ? "PASS " : "FAIL ") + "boughs that end in the air beside a street: " + inStreet + "; ends of boughs looked at: " + ends + ", edges of buttresses left out: " + plates);
        if (inStreet > 0) fails++;
        if (!only.isEmpty()) System.exit(fails == 0 ? 0 : 1);
        int[] same = same();
        if (same[1] > 0) fails++;
        System.out.println((same[1] == 0 ? "PASS " : "FAIL ") + "the same seed, another tree: " + same[1] + " in " + same[0] + " trees");
        int[] slope = slopes();
        System.out.println((slope[1] == 0 ? "PASS " : "FAIL ") + "wood in the air on slopes: " + slope[1] + " in " + slope[0] + " trees");
        if (slope[1] > 0) fails++;
        int[] high = high();
        System.out.println((high[0] <= TreeForm.tallest() && high[1] == 0 ? "PASS " : "FAIL ") + "nothing above TreeForm.tallest() = " + TreeForm.tallest() + ": highest block " + high[0]
                + "; kinds cut off by the grid of " + TreeGrowth.Y1 + ": " + high[1]);
        if (high[0] > TreeForm.tallest() || high[1] > 0) fails++;
        System.exit(fails == 0 ? 0 : 1);
    }

    /** Every kind at its full height: the highest block of all, and how many kinds are higher than the grid they grow in. */
    private static int[] high() {
        TreeGrowth g = new TreeGrowth();
        float[] room = new float[8];
        Arrays.fill(room, 0.6f);
        int top = 0, cut = 0;
        for (TreeForm f : TreeForm.all().values()) {
            if (f.shown(true) + 2 > TreeGrowth.Y1) cut++;
            for (int s = 0; s < 3; s++) {
                g.begin(f, s * 7919L + 29, TreeGrowth.OPEN, room, 0, 0);
                g.growTo(f.hHi);
                g.finish();
                for (int i = 0; i < g.leavesCount; i++) top = Math.max(top, g.ly[i]);
                for (int i = 0; i < g.crownCount; i++) top = Math.max(top, g.ky[i]);
                for (int i = 0; i < g.woodCount; i++) top = Math.max(top, g.wy[i]);
            }
        }
        return new int[] {top, cut};
    }

    /** Living, dead and growing trees from an instance that has grown others, against those of a fresh one: how many were looked at, how many differ. */
    private static int[] same() {
        TreeGrowth used = new TreeGrowth();
        int[] sum = new int[2];
        List<TreeForm> forms = new ArrayList<>(TreeForm.all().values());
        Random r = new Random(5);
        for (int k = 0; k < 6; k++) {
            Collections.shuffle(forms, r);
            for (TreeForm f : forms) {
                sum[0]++;
                if (sum(used, f, k) != sum(new TreeGrowth(), f, k)) sum[1]++;
            }
        }
        return sum;
    }

    private static long sum(TreeGrowth g, TreeForm f, int k) {
        float[] room = new float[8];
        Arrays.fill(room, k * 0.18f);
        boolean dead = k % 3 == 1, grows = k % 3 == 2;
        g.begin(f, 7919L * (1 + k), TreeGrowth.OPEN, room, 0, 0);
        g.growTo(f.heightMid() * (grows ? 0.6f : 1f));
        g.finish(!dead);
        if (grows && f.arch != TreeForm.Arch.PALM && f.arch != TreeForm.Arch.CACTUS) {
            // the wood that stands is read back, as in the game, and grows on
            Map<Integer, Integer> at = new HashMap<>();
            for (int i = 0; i < g.woodCount; i++) at.put(id(g.wx[i], g.wy[i], g.wz[i]), g.w[i]);
            g.begin(f, 7919L * (1 + k), TreeGrowth.OPEN, room, 0, 0);
            new StandingTree().read(new StandingTree.Cells() {
                @Override
                public int wood(int x, int y, int z) {
                    return x < -R || x > R || z < -R || z > R || y < -LOW || y >= H - LOW ? 0 : at.getOrDefault(id(x, y, z), 0);
                }

                @Override
                public int ground(int x, int z) {
                    return 0;
                }
            }, g, f.arch == TreeForm.Arch.MULTI);
            g.step(f.heightMid(), 4, f.heightMid());
        }
        TreeMap<Integer, Integer> cells = new TreeMap<>();
        for (int i = 0; i < g.woodCount; i++) cells.put(id(g.wx[i], g.wy[i], g.wz[i]), g.w[i]);
        for (int i = 0; i < g.leavesCount; i++) cells.put(id(g.lx[i], g.ly[i], g.lz[i]) - CELLS.length, (int) g.l[i]);
        for (int i = 0; i < g.crownCount; i++) cells.put(id(g.kx[i], g.ky[i], g.kz[i]) + CELLS.length, (int) g.ks[i]);
        long h = 7;
        for (Map.Entry<Integer, Integer> e : cells.entrySet()) h = h * 1000003 + e.getKey() * 31L + e.getValue();
        return h;
    }

    /** Every form on slopes up to 45 degrees: {trees, pieces of wood that do not reach the ground}. */
    private static int[] slopes() {
        int[] found = new int[2];
        TreeGrowth g = new TreeGrowth();
        Map<Integer, Integer> at = new HashMap<>();
        ArrayDeque<Integer> way = new ArrayDeque<>();
        for (TreeForm f : TreeForm.all().values()) {
            for (int k = 0; k < 16; k++) {
                double turn = k * 0.7, steep = 0.25 * (1 + k % 4);
                TreeGrowth.Site hill = new TreeGrowth.Site() {
                    @Override
                    public boolean free(int x, int y, int z) {
                        return y >= ground(x, z) || (x | z) == 0;
                    }

                    @Override
                    public float light(int x, int y, int z) {
                        return 1f;
                    }

                    @Override
                    public int ground(int x, int z) {
                        return (int) Math.round(steep * (x * Math.cos(turn) + z * Math.sin(turn)));
                    }
                };
                g.begin(f, k * 7919L + 5, hill, new float[TreeGrowth.SECTORS], 0, 0);
                g.growTo(k % 3 == 0 ? 0.5f * f.hHi : f.hHi);
                g.finish();
                found[0]++;
                at.clear();
                for (int i = 0; i < g.woodCount; i++) at.put(place(g.wx[i], g.wy[i], g.wz[i]), g.wy[i] - hill.ground(g.wx[i], g.wz[i]));
                while (!at.isEmpty()) {
                    int low = 99, first = at.keySet().iterator().next();
                    low = Math.min(low, at.remove(first));
                    way.add(first);
                    while (!way.isEmpty()) {
                        int c = way.poll();
                        for (int dy = -1; dy <= 1; dy++) {
                            for (int dz = -1; dz <= 1; dz++) {
                                for (int dx = -1; dx <= 1; dx++) {
                                    int next = c + place(dx, dy, dz) - place(0, 0, 0);
                                    Integer over = at.remove(next);
                                    if (over == null) continue;
                                    low = Math.min(low, over);
                                    way.add(next);
                                }
                            }
                        }
                    }
                    if (low > 0) found[1]++;
                }
            }
        }
        return found;
    }

    private static int place(int x, int y, int z) {
        return ((y + 40) * 256 + z + 128) * 256 + x + 128;
    }

    private static int id(int x, int y, int z) {
        return ((y + LOW) * S + z + R) * S + x + R;
    }

    /** 0 nothing, 1 leaves, 2 wood, 3 rosette. */
    private static int at(int x, int y, int z) {
        return Math.abs(x) > R || Math.abs(z) > R || y < -LOW || y >= H - LOW ? 0 : CELLS[id(x, y, z)];
    }

    private static void check(TreeForm f, TreeGrowth g, int[] bad) {
        Arrays.fill(CELLS, (byte) 0);
        tips = airy = 0;
        Set<Integer> bears = new HashSet<>();
        int top = 0;
        for (int i = 0; i < g.leavesCount; i++) {
            CELLS[id(g.lx[i], g.ly[i], g.lz[i])] = 1;
            top = Math.max(top, g.ly[i]);
        }
        for (int i = 0; i < g.crownCount; i++) CELLS[id(g.kx[i], g.ky[i], g.kz[i])] = 3;
        for (int i = 0; i < g.woodCount; i++) CELLS[id(g.wx[i], g.wy[i], g.wz[i])] = 2;
        for (int i = 0; i < g.woodCount; i++) {
            if (Wood.kind(g.w[i]) != Wood.BRANCH) continue;
            int d = Wood.dir(g.w[i]), x = g.wx[i] + Dirs.DX[d], y = g.wy[i] + Dirs.DY[d], z = g.wz[i] + Dirs.DZ[d];
            bears.add(id(x, y, z));
            if (g.wy[i] > 0 && at(x, y, z) != 2) bad[0]++;
        }
        boolean rosettes = f.arch == TreeForm.Arch.FORKED, pointed = f.arch == TreeForm.Arch.LEADER || f.arch == TreeForm.Arch.SPREADING && f.leader > 0.9f;
        for (int i = 0; i < g.woodCount; i++) {
            int x = g.wx[i], y = g.wy[i], z = g.wz[i];
            // an end in the air: roots go down, stilts and knees are low
            if (Wood.kind(g.w[i]) != Wood.BRANCH || y < 2 || y < 0.2f * g.height() || Dirs.DY[Wood.dir(g.w[i])] > 0 || bears.contains(id(x, y, z))) continue;
            if (rosettes) {
                if (at(x, y + 1, z) != 3) bad[3]++;
                continue;
            }
            // a limb that goes on inside the wood of the trunk is no end
            if (at(x, y + 1, z) == 2) continue;
            // nor is the edge of a buttress that a wall cuts off: no higher than the plates of its kind, and wood under it down to the ground
            if (y <= Math.min(1.25f * f.buttress, 0.5f * g.height())) {
                int foot = y - 1;
                while (foot >= 0 && at(x, foot, z) == 2) foot--;
                if (foot < 0) {
                    plates++;
                    continue;
                }
            }
            tips++;
            if (fromLeaf(x, y, z, Wood.dir(g.w[i])) > 0.5) {
                bad[7]++;
                airy++;
                if (Boolean.getBoolean("show")) {
                    StringBuilder o = new StringBuilder("    end in the air of " + f.id + ", " + g.height() + " high, at " + x + " " + y + " " + z + ", hangs on " + Dirs.DX[Wood.dir(g.w[i])] + " " + Dirs.DY[Wood.dir(g.w[i])] + " " + Dirs.DZ[Wood.dir(g.w[i])] + ", " + g.w[i] + "; round it, from below:");
                    for (int k = 0; k < 27; k++) o.append(k % 9 == 0 ? " " : k % 3 == 0 ? "/" : "").append(at(x + k % 3 - 1, y + k / 9 - 1, z + k / 3 % 3 - 1));
                    System.out.println(o);
                }
            }
            // the shaded heart of a dense crown has no leaves, but a shell of them round it
            int beside = 0, round = 0;
            for (int k = 0; k < 125; k++) {
                int dx = k % 5 - 2, dy = k / 25 - 2, dz = k / 5 % 5 - 2;
                if (at(x + dx, y + dy, z + dz) != 1) continue;
                round++;
                if (Math.abs(dx) < 2 && Math.abs(dy) < 2 && Math.abs(dz) < 2) beside++;
            }
            if (beside == 0 && round < 12) {
                bad[2]++;
                if (Boolean.getBoolean("show")) System.out.println("    bare end of " + f.id + " " + g.height() + " high at " + x + " " + y + " " + z);
            }
        }
        int[] layer = new int[H];
        for (int i = 0; i < g.leavesCount; i++) {
            int x = g.lx[i], y = g.ly[i], z = g.lz[i], near = 0, round = 0;
            if (y >= 0) layer[y]++;
            for (int k = 0; k < 9; k++) if (k != 4 && at(x + k % 3 - 1, y, z + k / 3 - 1) != 0) round++;
            if (at(x + 1, y, z) != 0 || at(x - 1, y, z) != 0 || at(x, y, z + 1) != 0 || at(x, y, z - 1) != 0) near++;
            if (at(x, y + 1, z) != 0 || at(x, y - 1, z) != 0) near++;
            if (near == 0) bad[1]++;
            int others = 0;
            for (int k = 0; k < 27 && others == 0; k++) if (k != 13 && at(x + k % 3 - 1, y + k / 9 - 1, z + k / 3 % 3 - 1) == 1) others++;
            if (others == 0 && g.leavesCount > 11) bad[8]++;
            if (!pointed && round == 0 && at(x, y - 1, z) == 1 && at(x, y + 1, z) == 0) bad[4]++;
        }
        if (rosettes) return;
        bad[5] += holes(0, top) + holes(1, top);
        if (g.height() > 12) return;   // whorls and tiers of big trees leave room between them
        int below = 0;
        for (int y = 0; y < top; y++) {
            int above = 0;
            for (int k = y + 1; k <= top; k++) above = Math.max(above, layer[k]);
            if (layer[y] == 0 && below >= 6 && above >= 6) bad[6]++;
            below = Math.max(below, layer[y]);
        }
    }

    /** Openings two or more blocks wide with leaves on all sides, seen along the x or the z axis. */
    private static int holes(int axis, int top) {
        int h = top + 2, found = 0;
        byte[] seen = new byte[h * S];
        for (int y = 0; y < h; y++) {
            for (int u = -R; u <= R; u++) {
                int c = 0;
                for (int d = -R; d <= R && c != 1; d++) {
                    int there = axis == 0 ? at(u, y, d) : at(d, y, u);
                    if (there != 0) c = there;
                }
                seen[y * S + u + R] = (byte) c;
            }
        }
        ArrayDeque<Integer> way = new ArrayDeque<>();
        for (int s = S; s < h * S; s++) {
            if (seen[s] != 0) continue;
            boolean out = false, leafy = true, wide = false;
            seen[s] = 9;
            way.add(s);
            while (!way.isEmpty()) {
                int c = way.poll(), u = c % S, y = c / S;
                if (u == 0 || u == S - 1 || y <= 1 || y == h - 1) out = true;
                if (u + 1 < S && (seen[c + 1] == 0 || seen[c + 1] == 9)) wide = true;
                for (int q : new int[]{u + 1 < S ? c + 1 : -1, u > 0 ? c - 1 : -1, y + 1 < h ? c + S : -1, y > 1 ? c - S : -1}) {
                    if (q < 0) continue;
                    if (seen[q] == 2) leafy = false;
                    if (seen[q] != 0) continue;
                    seen[q] = 9;
                    way.add(q);
                }
            }
            if (!out && leafy && wide) found++;
        }
        return found;
    }
}
