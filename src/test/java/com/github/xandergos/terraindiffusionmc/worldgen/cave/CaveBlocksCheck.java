package com.github.xandergos.terraindiffusionmc.worldgen.cave;

import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.End;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Kind;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Mark;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveNet.Piece;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Digs the caves of made-up land block by block and looks at what comes out: no water beside air it could run into, rock over
 * every cave, nothing open where something is built, no floor of one block, water in dips, and ways that are still open. Each
 * rule is left out once, which must be found.
 */
public final class CaveBlocksCheck {
    private static int failed;
    /** Only the first look at a land, with the places where a roof is thin. */
    static boolean where;

    /** With the name of a land only that one, with a second word only the first look at it. */
    public static void main(String[] args) {
        where = args.length > 1;
        if (args.length > 1 && args[1].equals("brooks")) {
            brooks(PlantedLand.Look.valueOf(args[0]), 1024);
            return;
        }
        shapes();
        PlantedLand.Look[] looks = {PlantedLand.Look.KARST, PlantedLand.Look.BEDS, PlantedLand.Look.TILTED, PlantedLand.Look.PLAIN, PlantedLand.Look.HARD};
        for (PlantedLand.Look look : args.length == 0 ? looks : new PlantedLand.Look[]{PlantedLand.Look.valueOf(args[0])})
            land(look, look == PlantedLand.Look.HARD ? 2048 : 1024, CaveNetCheck.SEED);   // (few clefts in a region: four of them)
        if (args.length == 0 || args[0].equals("KARST")) brooks(PlantedLand.Look.KARST, 1024);
        if (args.length == 0 || args[0].equals("BEDS")) brooks(PlantedLand.Look.BEDS, 1024);
        System.out.println(failed == 0 ? "cave blocks: all checks passed" : "cave blocks: " + failed + " checks FAILED");
        if (failed > 0) System.exit(1);
    }

    /** What fits into the build ({@link CavesCheck}): a small land that still holds every kind of passage, with all planted faults. */
    static int small() {
        shapes();
        land(PlantedLand.Look.KARST, SMALL, 2);
        wider();
        brooks(PlantedLand.Look.KARST, SMALL);
        return failed;
    }

    /** The smallest land with caves that fall, shafts with a way past them, halls, mouths and houses over passages. */
    private static final int SMALL = 640;

    private static void land(PlantedLand.Look look, int size, long seed) {
        boolean whole = size > SMALL;
        PlantedLand land = new PlantedLand(size, 3.75, 0, look);
        CavePlan plan = new CavePlan(land, land, seed, CavePlan.MANY);
        CaveNet[] nets = solve(plan);
        Finished ground = new Finished(land, nets);
        CaveBlocks blocks = new CaveBlocks(plan, r -> nets[r], ground);
        Dug all = new Dug(plan, blocks, ground, null, 0);
        int[] found = all.faults(nets);
        say(found[0] + found[1] + found[2] + found[3] + found[11] == 0, look + ": " + all.say(found));
        say(found[4] <= 0.01 * found[7] && found[5] <= 0.1 * found[8], look + ": of " + found[7] + " pieces " + found[4] + " are not open from end to end, of " + found[8] + " mouths and shafts that may be open " + found[5] + " are not; "
                + all.shut() + " stay shut");
        if (look == PlantedLand.Look.HARD) say(found[7] >= 40 && found[8] >= 8, look + ": " + found[7] + " pieces of clefts and " + found[8] + " mouths looked at");
        // (KARST has no streams on beds, PLAIN only flooded caves)
        if (look == PlantedLand.Look.BEDS || look == PlantedLand.Look.TILTED) say(found[6] == 0 && found[9] > 5, look + ": " + found[9] + " dips along beds, " + found[6] + " of them dry");
        System.out.printf("    %.2f ms of processor time a chunk with caves, %.1f at most, %.1f blocks of air and %.1f of water a chunk%n", all.ms / all.chunks, all.worst, all.air * 256.0 / land.size / land.size, all.water * 256.0 / land.size / land.size);
        int[] heaps = all.heaps(nets);
        if (heaps[0] >= 4) say(heaps[1] > 0.6 * heaps[0] && heaps[2] == 0, look + ": of " + heaps[0] + " dry feet of shafts " + heaps[1] + " have a heap; " + heaps[2] + " of its blocks lie in the middle of a passage");
        if (where) {
            edges(look, 2048);
            return;
        }
        int[] ways = all.ways(nets);
        say(ways[1] >= 0.975 * ways[0], look + ": a body two blocks high comes along " + ways[1] + " of " + ways[0] + " ways from passage to passage, both ways, one block up or down at a time or swimming");
        // what must be found: each by itself, and in the build a few at a time
        List<Planted> faults = new ArrayList<>();
        if (look == PlantedLand.Look.KARST) {
            // every tenth passage three blocks too high
            CaveNet[] steps = raised(nets, (net, i) -> i % 10 == 0 && net.pieces.get(i).kind() == Kind.TUBE);
            faults.add(new Planted("steps of three blocks: a body comes along %d of %d ways", new CaveBlocks(plan, r -> steps[r], ground), null, d -> d.ways(steps),
                    bad -> bad[1] < 0.975 * bad[0], bad -> new Object[]{bad[1], bad[0]}));
        }
        if (heaps[0] >= 4) faults.add(new Planted("heaps that shut the passage: %d blocks found in the middle of one, %d before", without(plan, nets, ground, 10), null, d -> d.heaps(nets),
                bad -> bad[2] > heaps[2], bad -> new Object[]{bad[2], heaps[2]}));
        if (look == PlantedLand.Look.KARST) {
            int[] climbs = all.climbs(nets, -1);
            say(climbs[0] >= 1 && climbs[3] >= 2 && climbs[2] == climbs[1] && climbs[4] == climbs[3], look + ": into " + climbs[2] + " of " + climbs[1] + " canyons of " + climbs[0] + " caves that fall one gets on foot from the open air, and past " + climbs[4] + " of " + climbs[3] + " shafts deeper than 8 blocks");
            // no way round any shaft
            boolean[][] rounds = Arrays.stream(nets).map(CaveBlocksCheck::rounds).toArray(boolean[][]::new);
            CaveNet[] steep = raised(nets, (net, i) -> rounds[Arrays.asList(nets).indexOf(net)][i]);
            faults.add(new Planted("ways round shafts three blocks too high: past %d of %d", new CaveBlocks(plan, r -> steep[r], ground), null, d -> d.climbs(steep, -1),
                    bad -> bad[4] < climbs[4], bad -> new Object[]{bad[4], bad[3]}));
            int[] off = all.keepsOff(nets, blocks), over = all.keepsOff(nets, without(plan, nets, ground, 13));
            say(off[0] >= 1 && off[1] >= 2 && off[3] == 0 && off[4] == 0 && over[3] > off[2] / 2 && over[4] > off[2] / 2, look + ": on " + off[2] + " places on the ways in at " + off[0] + " swallow holes and " + off[1]
                    + " mouths " + off[3] + " trunks may stand too near and " + off[4] + " leaves hang too low; planted fault, trees as they come: " + over[3] + " and " + over[4]);
            int bare = all.keepsOff(nets, without(plan, nets, ground, 14))[3];
            if (!whole) say(bare > 0, look + ": planted fault, heights over the rock where rubble lies on the way: " + bare + " places with a trunk too near");
            walls(plan, nets, ground, blocks, all, ways, climbs);
            order(plan, nets, ground, all, seed);
            // a passage filled in
            Piece p = nets[0].pieces.stream().filter(q -> q.kind() == Kind.TUBE && q.level() > 0 && q.length() > 14 && plan.ground.top(q.ax(), q.az()) - q.ay() > 30 && plan.ground.top(q.bx(), q.bz()) - q.by() > 30).skip(3).findFirst().orElseThrow();
            faults.add(new Planted("a passage filled in: %d pieces found closed, %d before", blocks, p, d -> d.faults(nets), bad -> bad[4] > found[4], bad -> new Object[]{bad[4], found[4]}));
        }
        String[] rules = {"", "water is sealed", "a roof is kept", "what is built is spared", "floors are two blocks thick", "dips hold water", "mouths are led on to the finished ground", "nothing loose lies over a cave"};
        int[] sees = {0, 0, 1, 2, 3, 6, 5, 11};
        for (int k = 1; k < rules.length; k++) {
            if (k == 5 && look != PlantedLand.Look.BEDS || k != 5 && look != PlantedLand.Look.KARST || (k == 1 || k == 6) && !whole) continue;
            int at = sees[k];
            faults.add(new Planted("not kept that " + rules[k] + ": %d places found, %d before", without(plan, nets, ground, k), null, d -> d.faults(nets),
                    bad -> bad[at] > Math.max(3, 2 * found[at]), bad -> new Object[]{bad[at], found[at]}));
        }
        List<int[]> seen = (whole ? faults.stream() : faults.parallelStream()).map(q -> q.look.apply(new Dug(plan, q.blocks, ground, q.filled, 0))).toList();
        for (int q = 0; q < faults.size(); q++) say(faults.get(q).found.test(seen.get(q)), look + ": planted fault, " + String.format(faults.get(q).name, faults.get(q).tell.apply(seen.get(q))));
        edges(look, whole ? 2048 : 1056);
        if (look == PlantedLand.Look.KARST || look == PlantedLand.Look.BEDS) shortcuts(look, size);
    }

    /** Shafts with walls as falling water cuts them: no level like the next, but no way past, no way down and no more dug than there was. */
    private static void walls(CavePlan plan, CaveNet[] nets, Finished ground, CaveBlocks blocks, Dug all, int[] ways, int[] climbs) {
        int[][] n = new int[2][5];
        for (int r = 0; r < nets.length; r++)
            for (Map.Entry<Piece, CaveShaft> e : blocks.shafts(r).entrySet())
                for (int k = 0; k < 2; k++) levels(e.getKey(), e.getValue(), k == 1, n[k]);
        say(n[0][0] >= 10 && n[0][2] <= 0.3 * n[0][1] && n[0][3] == 0 && n[0][4] == 0, "KARST: " + n[0][0] + " shafts, " + n[0][2] + " of " + n[0][1] + " levels like the one below, " + n[0][3]
                + " that change by more than a block, " + n[0][4] + " shut in the middle");
        say(n[1][2] > 0.5 * n[1][1], "KARST: planted fault, shafts simply round (some lean a little): " + n[1][2] + " of " + n[1][1] + " levels like the one below");
        Dug round = new Dug(plan, without(plan, nets, ground, 15), ground, null, 0);
        long was = round.air + round.water, is = all.air + all.water;
        int[] on = round.ways(nets), up = round.climbs(nets, -1);
        say(Arrays.equals(on, ways) && Arrays.equals(up, climbs) && Math.abs(is - was) <= 0.007 * was && is != was, String.format("KARST: against round shafts %+.2f %% blocks are open; ways on foot %d and %d, past shafts %d and %d",
                100.0 * (is - was) / was, ways[1], on[1], climbs[4], up[4]));
    }

    /** Adds to {shafts, levels with one below, those like it, those with more than a block between, those shut in the middle}. */
    private static void levels(Piece p, CaveShaft s, boolean round, int[] n) {
        n[0]++;
        int[] was = null;
        for (int k = 0; k < s.levels(); k++) {
            int[] is = s.level(k);
            int all = 0, far = 0;
            for (int j = 0; j < is.length; j++) {
                if (round) {
                    is[j] = 0;
                    for (int i = 0; i < is.length; i++) if (CaveShape.open(p, s.x0 + i + 0.5, s.low + k + 0.5, s.z0 + j + 0.5)) is[j] |= 1 << i;
                }
                all |= is[j];
            }
            if (all == 0) continue;
            double t = Math.max(0, Math.min(1, (p.ay() - s.low - k - 0.5) / (p.ay() - p.by())));
            if ((is[(int) Math.floor(p.az() + t * (p.bz() - p.az())) - s.z0] >> (int) Math.floor(p.ax() + t * (p.bx() - p.ax())) - s.x0 & 1) == 0) n[4]++;
            if (was != null) {
                n[1]++;
                if (Arrays.equals(was, is)) n[2]++;
                for (int j = 0; j < is.length; j++) far |= is[j] & ~about(was, j) | was[j] & ~about(is, j);
                if (far != 0) n[3]++;
            }
            was = is;
        }
    }

    private static int about(int[] rows, int j) {
        int out = 0;
        for (int k = Math.max(0, j - 1); k <= Math.min(rows.length - 1, j + 1); k++) out |= rows[k] | rows[k] << 1 | rows[k] >>> 1;
        return out;
    }

    /** A fault put in on purpose: how it is dug, what then is counted, and whether that shows it. */
    private record Planted(String name, CaveBlocks blocks, Piece filled, java.util.function.Function<Dug, int[]> look, java.util.function.Predicate<int[]> found, java.util.function.Function<int[], Object[]> tell) {
    }

    private static CaveBlocks without(CavePlan plan, CaveNet[] nets, Finished ground, int rule) {
        CaveBlocks out = new CaveBlocks(plan, r -> nets[r], ground);
        out.without = rule;
        return out;
    }

    private interface Which {
        boolean one(CaveNet net, int piece);
    }

    /** Some pieces three blocks too high. */
    private static CaveNet[] raised(CaveNet[] nets, Which which) {
        CaveNet[] out = new CaveNet[nets.length];
        for (int n = 0; n < nets.length; n++) {
            List<Piece> pieces = new ArrayList<>(nets[n].pieces);
            for (int i = 0; i < pieces.size(); i++) {
                Piece p = pieces.get(i);
                if (which.one(nets[n], i)) pieces.set(i, new Piece(p.kind(), p.level(), p.ax(), p.ay() + 3, p.az(), p.bx(), p.by() + 3, p.bz(), p.half(), p.high(), p.slot(), p.lift(), p.pool()));
            }
            out[n] = new CaveNet(nets[n].water, nets[n].levels, pieces, nets[n].next, nets[n].marks);
        }
        return out;
    }

    /** What a smaller land has too little of: water that meets a dry passage, and mouths. */
    private static void wider() {
        PlantedLand land = new PlantedLand(832, 3.75, 0, PlantedLand.Look.KARST);
        CavePlan plan = new CavePlan(land, land, CaveNetCheck.SEED, CavePlan.MANY);
        CaveNet[] nets = solve(plan);
        Finished ground = new Finished(land, nets);
        int[][] n = java.util.stream.IntStream.of(0, 1, 6).parallel().mapToObj(k -> new Dug(plan, without(plan, nets, ground, k), ground, null, 0).faults(nets)).toArray(int[][]::new);
        say(n[0][0] == 0 && n[1][0] > 3, "KARST, 832 blocks: " + n[0][0] + " places where water would run; planted fault, not kept that water is sealed: " + n[1][0]);
        say(n[0][5] <= 0.1 * n[0][8] && n[2][5] > Math.max(3, 2 * n[0][5]), "KARST, 832 blocks: " + n[0][5] + " of " + n[0][8] + " openings shut; planted fault, not kept that mouths are led on to the finished ground: " + n[2][5] + " of " + n[2][8]);
    }

    /** The canyons that lead round a shaft: from where no water comes in to where it comes back to the shaft's. */
    static boolean[] rounds(CaveNet net) {
        int[] in = new int[net.pieces.size()];
        for (int o : net.next) if (o >= 0) in[o]++;
        for (Mark m : net.marks) if (m.next() >= 0) in[m.next()] += 2;
        boolean[] out = new boolean[in.length];
        for (int i = 0; i < in.length; i++)
            if (in[i] == 0) for (int k = i; k >= 0 && in[k] < 2 && net.pieces.get(k).kind() == Kind.CANYON; k = net.next[k]) out[k] = true;
        return out;
    }

    /** Passages and clefts of all regions. */
    private static CaveNet[] solve(CavePlan plan) {
        CaveNet[] out = new CaveNet[plan.regions()];
        for (int r = 0; r < out.length; r++) out[r] = plan.solve(r);
        return out;
    }

    /** Four regions, only what lies along the edges between them. */
    private static void edges(PlantedLand.Look look, int size) {
        PlantedLand land = new PlantedLand(size, 3.75, 0, look);
        CavePlan plan = new CavePlan(land, land, CaveNetCheck.SEED, CavePlan.MANY);
        CaveNet[] nets = solve(plan);
        Finished ground = new Finished(land, nets);
        Dug all = new Dug(plan, new CaveBlocks(plan, r -> nets[r], ground), ground, null, 64);
        int[] found = all.faults(nets);
        int gates = 0;
        for (CaveNet net : nets) for (Piece p : net.pieces) if (p.kind() == Kind.GATE) gates++;
        say(found[0] + found[1] + found[2] + found[3] + found[11] == 0 && found[4] <= 0.01 * found[7] && found[10] == 0, look + ", along the edges between four regions: " + all.say(found) + "; of " + found[7] + " pieces, " + gates + " gates in all; " + found[4] + " pieces are not open, " + found[10] + " of them gates");
        if (where) why(plan, nets, ground, all.closed);
        // a gate filled in, seen from both sides
        Piece gate = nets[0].pieces.stream().filter(p -> p.kind() == Kind.GATE).findFirst().orElse(null);
        if (gate == null) return;
        int[] bad = new Dug(plan, new CaveBlocks(plan, r -> nets[r], ground), ground, gate, 64).faults(nets);
        say(bad[10] > 0, look + ": planted fault, a gate between regions filled in: " + bad[10] + " gates found closed, " + found[10] + " before");
    }

    /** Brooks that the plan knows nothing of, as those that come from the cell beside, close to the ways in: none of their water may run into one. */
    private static void brooks(PlantedLand.Look look, int size) {
        PlantedLand land = new PlantedLand(size, 3.75, 0, look);
        CavePlan plan = new CavePlan(land, land, CaveNetCheck.SEED, CavePlan.MANY);
        CaveNet[] nets = solve(plan);
        for (int without : new int[]{0, 12}) {
            Finished ground = new Finished(land, nets);
            int n = ground.brooks(nets);
            CaveBlocks blocks = new CaveBlocks(plan, r -> nets[r], ground);
            blocks.without = without;
            Dug d = new Dug(plan, blocks, ground, null, 0);
            int[] f = d.faults(nets);
            if (without == 0) say(f[0] == 0, look + ": " + n + " brooks end or pass within 14 blocks of a way in: " + f[0] + " blocks of it open beside or under their water; " + d.shut() + " stay shut");
            else say(f[0] > 0, look + ": planted fault, nobody looks where the finished water is: " + f[0] + " blocks open beside or under it");
        }
    }

    /** What saves work must not change a block: columns dug with every piece of their region, against the way the game digs them. */
    private static void shortcuts(PlantedLand.Look look, int size) {
        PlantedLand land = new PlantedLand(size, 3.75, 0, look);
        CavePlan plan = new CavePlan(land, land, CaveNetCheck.SEED, CavePlan.MANY);
        CaveNet[] nets = solve(plan);
        Finished ground = new Finished(land, nets);
        CaveBlocks[] b = new CaveBlocks[3];
        for (int k = 0; k < 3; k++) {
            b[k] = new CaveBlocks(plan, r -> nets[r], ground);
            b[k].without = new int[]{0, 8, 9}[k];
        }
        java.util.Random random = new java.util.Random(8);
        long[] n = new long[3];
        int columns = 0;
        for (int k = 0; k < 150; k++) {
            int x = random.nextInt(land.size() / 16) * 16, z = random.nextInt(land.size() / 16) * 16;
            if (b[0].column(x, z).rows().length == 0) continue;
            columns++;
            CaveBlocks.Column[] c = {b[0].column(x, z), b[1].column(x, z), b[2].column(x, z)};
            for (int row : c[1].rows()) {
                byte[][] s = new byte[3][4096];
                for (int q = 0; q < 3; q++) c[q].section(row * 16, s[q]);
                for (int i = 0; i < 4096; i++) {
                    if (s[1][i] != CaveBlocks.ROCK) n[2]++;
                    if (s[0][i] != s[1][i]) n[0]++;
                    if (s[2][i] != s[1][i]) n[1]++;
                }
            }
        }
        say(n[0] == 0 && n[2] > 10_000, look + ": " + columns + " columns dug with and without short cuts, " + n[2] + " blocks: " + n[0] + " differ");
        say(n[1] > 0, look + ": planted fault, a short cut that cuts too much: " + n[1] + " blocks differ");
    }

    /** Which rule closes the pieces that are not open: those that open when it is left out. */
    private static void why(CavePlan plan, CaveNet[] nets, Finished ground, List<Piece> closed) {
        int[] rules = {1, 2, 4};
        String[] names = {"meeting waters", "roof", "thin floors"};
        List<List<Piece>> still = new ArrayList<>();
        for (int k : rules) {
            CaveBlocks other = new CaveBlocks(plan, r -> nets[r], ground);
            other.without = k;
            Dug d = new Dug(plan, other, ground, null, 64);
            d.faults(nets);
            still.add(d.closed);
        }
        for (Piece p : closed) {
            StringBuilder s = new StringBuilder();
            for (int k = 0; k < rules.length; k++) if (!still.get(k).contains(p)) s.append(names[k]).append(' ');
            System.out.println("    " + p.kind() + " closed by: " + (s.isEmpty() ? "none of them alone" : s));
        }
    }

    /** Passages of every kind and slope by themselves: open from one end to the other. */
    private static void shapes() {
        java.util.Random r = new java.util.Random(3);
        int[] closed = new int[2];
        int all = 0;
        for (Kind kind : Kind.values()) {
            if (kind == Kind.ROOM) continue;
            for (int k = 0; k < 400; k++, all++) {
                double fall = 12 * r.nextDouble() * (r.nextBoolean() ? 1 : -1), flat = k % 5 == 0 ? 0 : 12 * r.nextDouble(), u = 2 * Math.PI * r.nextDouble(), x = 20 + r.nextInt(2) * r.nextDouble(), z = 20 + r.nextInt(2) * r.nextDouble(), y = 20 + r.nextDouble();
                // (cracks are the narrowest, the others at least three blocks wide)
                boolean crack = kind == Kind.CLEFT;
                Piece p = new Piece(kind, 0, x, y, z, x + flat * Math.cos(u), y + fall, z + flat * Math.sin(u), crack ? 0.9 : 1.4 + 2 * r.nextDouble(), crack ? 1.6 : 1.5 + 2 * r.nextDouble(), 0, Double.NaN);
                for (int w = 0; w < 2; w++) if (!through(p, w == 0)) closed[w]++;
            }
        }
        say(closed[0] == 0, "passages by themselves: " + closed[0] + " of " + all + " are not open from end to end");
        say(closed[1] > 100, "planted: steep ones not followed upwards, found: " + closed[1] + " of " + all + " are not open");
        // windings of four narrow passages with a canyon before and behind them, as in caves that fall
        CaveAfoot feet = new CaveAfoot();
        int[] shut = new int[3];
        for (int k = 0; k < 1000; k++) {
            double u = 2 * Math.PI * r.nextDouble(), v = u + Math.toRadians(55 + 70 * r.nextDouble()), fall = 2.5 + 2.5 * r.nextDouble(), side = Math.max(5, fall / 0.8);
            double[] at = {40 + r.nextDouble(), 60 + r.nextDouble(), 40 + r.nextDouble()};
            List<Piece> way = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                double d = i == 0 || i == 1 ? u : i == 2 ? v : i == 3 || i == 5 ? u + Math.PI : v + Math.PI, l = i == 0 || i == 5 ? 12 : side, down = i == 0 || i == 5 ? 1 : fall;
                boolean small = i > 0 && i < 5;
                double[] to = {at[0] + l * Math.cos(d), at[1] - down, at[2] + l * Math.sin(d)};
                way.add(new Piece(Kind.CANYON, 0, at[0], at[1], at[2], to[0], to[1], to[2], (small ? 1.3 : 1.1) + (small ? 0.5 : 0.8) * r.nextDouble(), (small ? 1.8 : 2.2) + (small ? 0.5 : 2.3) * r.nextDouble(), 0, Double.NaN));
                at = to;
            }
            Piece p = way.get(2);
            List<Piece> high = new ArrayList<>(way), over = new ArrayList<>(way);
            high.set(2, new Piece(p.kind(), 0, p.ax(), p.ay() + 3, p.az(), p.bx(), p.by() + 3, p.bz(), p.half(), p.high(), 0, Double.NaN));
            over.add(new Piece(Kind.SHAFT, 0, (p.ax() + p.bx()) / 2, p.ay() + 1, (p.az() + p.bz()) / 2, (p.ax() + p.bx()) / 2, p.ay() - 25, (p.az() + p.bz()) / 2, 2.5, 2.5, 0, Double.NaN));
            for (int w = 0; w < 3; w++) {
                List<Piece> on = w == 0 ? way : w == 1 ? high : over;
                boolean may = true;
                for (int i = 0; i < 5 && may; i++) may = feet.leads(on.get(i), on.get(i + 1), on);
                if (!may) shut[w]++;
            }
        }
        say(shut[0] <= 10, "windings: " + shut[0] + " of 1000 are shut to somebody on foot before their sizes are tried out");
        say(shut[1] > 950 && shut[2] > 950, "planted: a step of three blocks and a shaft across the way, found: " + shut[1] + " and " + shut[2] + " of 1000 are shut");
    }

    private static boolean through(Piece p, boolean both) {
        final int n = 44;
        java.util.BitSet open = new java.util.BitSet(n * n * n), seen = new java.util.BitSet(n * n * n);
        double[] b = CaveShape.box(p);
        for (int y = (int) b[1]; y <= b[4]; y++) for (int z = (int) b[2]; z <= b[5]; z++) for (int x = (int) b[0]; x <= b[3]; x++) if (CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5, both)) open.set((y * n + z) * n + x);
        int[] end = new int[2];
        for (int e = 0; e < 2; e++) {
            double best = 9, px = e == 0 ? p.ax() : p.bx(), py = e == 0 ? p.ay() : p.by(), pz = e == 0 ? p.az() : p.bz();
            end[e] = -1;
            for (int i = open.nextSetBit(0); i >= 0; i = open.nextSetBit(i + 1)) {
                double dx = i % n + 0.5 - px, dy = i / n / n + 0.5 - py, dz = i / n % n + 0.5 - pz, d = dx * dx + dy * dy + dz * dz;
                if (d >= best) continue;
                best = d;
                end[e] = i;
            }
            if (end[e] < 0) return false;
        }
        java.util.ArrayDeque<Integer> todo = new java.util.ArrayDeque<>(List.of(end[0]));
        seen.set(end[0]);
        while (!todo.isEmpty()) {
            int i = todo.poll();
            if (i == end[1]) return true;
            for (int d : new int[]{1, -1, n, -n, n * n, -n * n}) {
                int o = i + d;
                if (o < 0 || o >= n * n * n || !open.get(o) || seen.get(o)) continue;
                seen.set(o);
                todo.add(o);
            }
        }
        return false;
    }

    private static void say(boolean ok, String what) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) failed++;
    }

    /** The planted land some blocks higher or lower and rougher than the plan's, as finished ground can be, and houses beside every third mouth and shaft. */
    static final class Finished implements CaveBlocks.Land {
        final PlantedLand land;
        final List<double[]> houses = new ArrayList<>();
        final Map<Long, Integer> water = new HashMap<>();

        Finished(PlantedLand land, CaveNet[] nets) {
            this.land = land;
            for (double[] w : land.water())
                for (int x = -6; x <= 6; x++) for (int z = -4; z <= 4; z++) water.put((long) Math.floor(w[0] + x) << 32 | (long) Math.floor(w[1] + z), (int) w[2]);
            int k = 0;
            for (CaveNet net : nets)
                for (Mark m : net.marks)
                    if ((m.end() == End.SINK || m.end() == End.OLD_SPRING || m.end() == End.CONTACT || m.end() == End.MOUTH || m.end() == End.CLEFT) && k++ % 3 == 0)
                        houses.add(new double[]{m.x() - 4, m.z() - 3, m.x() + 3, m.z() + 5});
        }

        /** Three blocks wide, on the ground as it is: every other one ends beside a way in, the others run past. */
        int brooks(CaveNet[] nets) {
            Map<Long, Integer> more = new HashMap<>();
            int n = 0;
            for (CaveNet net : nets)
                for (Mark m : net.marks) {
                    if (m.end() != End.SINK && m.end() != End.OLD_SPRING && m.end() != End.CONTACT && m.end() != End.MOUTH || built(m.x() - 1, m.z() - 1, m.x() + 1, m.z() + 1)) continue;
                    long h = CavePlan.mix(0x51ED2701L + n);
                    double u = 2 * Math.PI * CavePlan.unit(h), dx = Math.cos(u), dz = Math.sin(u), far = 14 * CavePlan.unit(h + 1);
                    boolean ends = n++ % 2 == 0;
                    for (double t = ends ? far : -40; t <= 40; t += 0.5) {
                        double x = m.x() + (ends ? t * dx : far * dx - t * dz), z = m.z() + (ends ? t * dz : far * dz + t * dx);
                        for (int k = -1; k <= 1; k++) {
                            int px = (int) Math.floor(x - k * (ends ? dz : -dx)), pz = (int) Math.floor(z + k * (ends ? dx : dz));
                            if (water(px, pz) == CaveBlocks.NO_WATER) more.putIfAbsent((long) px << 32 | (long) pz, top((int) Math.floor(x), (int) Math.floor(z)));
                        }
                    }
                }
            water.putAll(more);
            return n;
        }

        @Override
        public int top(int x, int z) {
            int w = water(x, z);
            if (w != CaveBlocks.NO_WATER) return w - 3;
            return (int) Math.floor(land.top(x + 0.5, z + 0.5) + 1 + 5 * Math.sin(x / 47.0) * Math.cos(z / 53.0) + 2.5 * Math.sin(x / 7.0) * Math.cos(z / 9.0) + 1.5 * Math.sin(x / 3.1 + z / 4.3));
        }

        @Override
        public int water(int x, int z) {
            return water.getOrDefault((long) x << 32 | (long) z, CaveBlocks.NO_WATER);
        }

        @Override
        public int soil(int x, int z) {
            // up to five blocks, and very thick in places
            return CavePlan.unit(CavePlan.mix(Math.floorDiv(x, 96) * 0x3C6EF372L + Math.floorDiv(z, 96) * 0x1B873593L)) < 0.15 ? 14 : (int) (3 + 2.9 * Math.sin(x / 43.0) * Math.cos(z / 37.0));
        }

        @Override
        public boolean built(double x0, double z0, double x1, double z1) {
            for (double[] h : houses) if (h[0] < x1 && h[2] > x0 && h[1] < z1 && h[3] > z0) return true;
            return false;
        }
    }

    private static final byte OUTSIDE = 100, RIVER = 101;

    /** All blocks of a cell. */
    static final class Dug {
        final Map<Long, byte[]> sections = new HashMap<>();
        final Map<Long, int[]> names = new HashMap<>();
        final CavePlan plan;
        final CaveBlocks.Land ground;
        final int[] tops;
        final int[][] shut;
        final Piece filled;
        double ms, worst;
        int chunks;
        /** Pieces that are not open from end to end. */
        final List<Piece> closed = new ArrayList<>();
        long air, water;
        final int band;
        private int[] parent = new int[1 << 16];
        private int number;

        Dug(CavePlan plan, CaveBlocks blocks, CaveBlocks.Land ground, Piece filled, int band) {
            this(plan, blocks, ground, filled, band, -1);
        }

        /** @param only the one region to dig, -1 for all */
        Dug(CavePlan plan, CaveBlocks blocks, CaveBlocks.Land ground, Piece filled, int band, int only) {
            this.plan = plan;
            this.ground = ground;
            this.filled = filled;
            this.band = band;
            int size = plan.ground.size();
            tops = new int[size * size];
            for (int z = 0; z < size; z++) for (int x = 0; x < size; x++) tops[z * size + x] = ground.top(x, z);
            shut = new int[plan.regions()][];
            for (int r = 0; r < shut.length; r++) shut[r] = only < 0 || r == only ? blocks.shut(r) : new int[5];
            for (int z = 0; z < size; z += 16)
                for (int x = 0; x < size; x += 16) {
                    if (band > 0 && !near(x, x + 16) && !near(z, z + 16) || only >= 0 && z / plan.blocks * plan.n + x / plan.blocks != only) continue;
                    double t = CaveNetCheck.cpu();
                    CaveBlocks.Column column = blocks.column(x, z);
                    int[] rows = column.rows();
                    for (int row : rows) {
                        byte[] s = new byte[4096];
                        if (column.section(row * 16, s)) sections.put(key(x >> 4, row, z >> 4), s);
                    }
                    t = CaveNetCheck.cpu() - t;
                    if (rows.length == 0) continue;
                    ms += t;
                    worst = Math.max(worst, t);
                    chunks++;
                }
            for (byte[] s : sections.values())
                for (byte b : s) {
                    if (b == CaveBlocks.AIR) air++;
                    if (b == CaveBlocks.WATER) water++;
                }
        }

        String shut() {
            int[] n = new int[5];
            for (int[] s : shut) for (int k = 0; k < 5; k++) n[k] += s[k];
            return n[0] + " that do not get out, " + n[1] + " at water, " + n[2] + " at a house, " + n[3] + " in thick soil and " + n[4] + " beside a larger one";
        }

        /** Whether a block has open air over it and what lies there is not the wall of a passage. */
        private boolean heap(int x, int y, int z) {
            byte up = at(x, y + 1, z);
            return !rock(up) || up == CaveBlocks.EARTH || up == CaveBlocks.GRAVEL || up == CaveBlocks.RUBBLE;
        }

        /** Whether a block would slide or fall. */
        private boolean loose(int x, int y, int z) {
            int size = plan.ground.size();
            if (x < 0 || z < 0 || x >= size || z >= size || y >= tops[z * size + x]) return false;
            byte b = at(x, y, z);
            return b == CaveBlocks.GRAVEL || b == CaveBlocks.EARTH || b == CaveBlocks.CLAY || b == CaveBlocks.ROCK && y >= tops[z * size + x] - ground.soil(x, z);
        }

        /** Whether a stretch along x or z lies about the edge between regions. */
        private boolean near(double a, double b) {
            return a >= plan.blocks - band && b <= plan.blocks + band;
        }

        static long key(int cx, int row, int cz) {
            return (long) (row + 4096) << 40 | (long) cz << 20 | cx;
        }

        byte at(int x, int y, int z) {
            int size = plan.ground.size();
            if (x < 0 || z < 0 || x >= size || z >= size) return CaveBlocks.ROCK;
            if (y >= tops[z * size + x]) return y < ground.water(x, z) ? RIVER : OUTSIDE;
            byte[] s = sections.get(key(x >> 4, y >> 4, z >> 4));
            if (s == null) return CaveBlocks.ROCK;
            byte b = s[(y & 15) << 8 | (z & 15) << 4 | x & 15];
            return filled != null && b != CaveBlocks.ROCK && Math.hypot(x + 0.5 - (filled.ax() + filled.bx()) / 2, z + 0.5 - (filled.az() + filled.bz()) / 2) < 5 && Math.abs(y - (filled.ay() + filled.by()) / 2) < 12 ? CaveBlocks.ROCK : b;
        }

        static boolean rock(byte b) {
            return b == CaveBlocks.ROCK || b >= CaveBlocks.FLOWSTONE && b <= CaveBlocks.EARTH;
        }

        private static boolean dry(byte b) {
            return !rock(b) && b != CaveBlocks.WATER && b != RIVER;
        }

        /**
         * {water with a dry block beside or under it, open blocks under too little ground, open ones at a house, floors of one block,
         * pieces not open from end to end, mouths and shafts that do not get out, dry dips, pieces, mouths and shafts, dips, gates not open, loose blocks over open ones}
         */
        int[] faults(CaveNet[] nets) {
            int[] out = new int[12];
            // places where the surface may be open
            List<double[]> ways = new ArrayList<>();
            for (CaveNet net : nets) {
                for (Mark m : net.marks) if (m.end() == End.SINK) ways.add(new double[]{m.x(), m.z(), m.x(), m.z(), net.pieces.get(m.next()).kind() == Kind.CANYON ? 42 : 25});
                for (Mark m : net.marks) if (m.end() == End.CLEFT) ways.add(new double[]{m.x(), m.z(), m.x(), m.z(), 40});
                for (Piece p : net.pieces) if (p.kind() == Kind.MOUTH) ways.add(new double[]{p.ax(), p.az(), p.bx(), p.bz(), 34});
            }
            for (Map.Entry<Long, byte[]> e : sections.entrySet()) {
                int cx = (int) (e.getKey() & 0xfffff) * 16, cz = (int) (e.getKey() >> 20 & 0xfffff) * 16, row = ((int) (e.getKey() >> 40) - 4096) * 16;
                byte[] s = e.getValue();
                for (int i = 0; i < 4096; i++) {
                    if (s[i] == CaveBlocks.ROCK) continue;
                    int x = cx + (i & 15), y = row + (i >> 8), z = cz + (i >> 4 & 15);
                    byte b = at(x, y, z);
                    if (b >= CaveBlocks.FLOWSTONE && b < CaveBlocks.EARTH && y >= tops[z * plan.ground.size() + x] - ground.soil(x, z) && !heap(x, y, z)) out[11]++;
                    if (rock(b)) continue;
                    if (b == CaveBlocks.WATER) {
                        if (dry(at(x - 1, y, z)) || dry(at(x + 1, y, z)) || dry(at(x, y, z - 1)) || dry(at(x, y, z + 1)) || dry(at(x, y - 1, z))) out[0]++;
                    } else if (at(x - 1, y, z) == RIVER || at(x + 1, y, z) == RIVER || at(x, y, z - 1) == RIVER || at(x, y, z + 1) == RIVER || at(x, y + 1, z) == RIVER) out[0]++;
                    int size = plan.ground.size(), over = tops[z * size + x] - 1 - y;
                    if (over < CavePlan.ROOF) {
                        boolean may = false;
                        for (double[] w : ways) may |= aside(w, x, z) < w[4];
                        if (!may && out[1]++ < 8 && where) {
                            System.out.printf("    thin roof at %d %d %d, %d under the ground%n", x, y, z, over);
                            for (CaveNet net : nets) {
                                for (Piece p : net.pieces) if (CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5)) System.out.println("      " + p);
                                for (Mark m : net.marks) if (Math.hypot(m.x() - x, m.z() - z) < 60 && (m.end() == End.SINK)) System.out.println("      " + m);
                            }
                        }
                        if (ground.built(x - 3, z - 3, x + 4, z + 4)) out[2]++;
                    }
                    if (rock(at(x, y - 1, z)) && !rock(at(x, y - 2, z)) && out[3]++ < 8 && where) {
                        System.out.printf("    floor of one block under %d %d %d%n", x, y, z);
                        for (CaveNet net : nets) for (Piece p : net.pieces) if (CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5) || CaveShape.open(p, x + 0.5, y - 1.5, z + 0.5)) System.out.println("      " + p);
                    }
                    if (loose(x, y + 1, z) && out[11]++ < 6 && where) {
                        StringBuilder t = new StringBuilder("    loose over " + x + " " + y + " " + z + ", ground " + tops[z * size + x] + ", soil " + ground.soil(x, z) + ", from the ways out");
                        for (double[] w : ways) if (aside(w, x, z) < 60) t.append(String.format(java.util.Locale.ROOT, " %.1f", aside(w, x, z)));
                        System.out.println(t);
                    }
                }
            }
            join();
            for (int r = 0; r < nets.length; r++) {
                CaveNet net = nets[r];
                for (int i = 0; i < net.pieces.size(); i++) {
                    Piece p = net.pieces.get(i);
                    if (p.kind() == Kind.ROOM || band > 0 && !near(Math.min(p.ax(), p.bx()), Math.max(p.ax(), p.bx())) && !near(Math.min(p.az(), p.bz()), Math.max(p.az(), p.bz()))) continue;
                    boolean mouth = p.kind() == Kind.MOUTH, last = net.next[i] < 0;
                    int a = name(p.ax(), p.ay(), p.az()), b = name(p.bx(), p.by(), p.bz());
                    if (mouth) {
                        if (ground.built(Math.min(p.ax(), p.bx()) - 30, Math.min(p.az(), p.bz()) - 30, Math.max(p.ax(), p.bx()) + 30, Math.max(p.az(), p.bz()) + 30)) continue;
                        if (ground.soil((int) (last ? p.bx() : p.ax()), (int) (last ? p.bz() : p.az())) > 8 || twin(net, i)) continue;
                        double l = Math.max(1e-6, Math.hypot(p.bx() - p.ax(), p.bz() - p.az())) * (last ? 1 : -1);
                        if (!roofed(last ? p.bx() : p.ax(), p.ay(), last ? p.bz() : p.az(), (p.bx() - p.ax()) / l, (p.bz() - p.az()) / l, p.high())) continue;
                        out[8]++;
                        if (!out(last ? p.bx() : p.ax(), last ? p.by() : p.ay(), last ? p.bz() : p.az(), (p.bx() - p.ax()) / l, 0, (p.bz() - p.az()) / l)) shutUp(out, p, null);
                        continue;
                    }
                    if (p.pool() == p.pool() && p.kind() == Kind.STREAM && p.ay() - CaveContacts.OVER < p.pool() - 1.6) {
                        out[9]++;
                        boolean wet = false;
                        for (int y = (int) Math.floor(p.ay()) - 2; y < p.pool(); y++) wet |= at((int) Math.floor(p.ax()), y, (int) Math.floor(p.az())) == CaveBlocks.WATER;
                        if (!wet) out[6]++;
                    }
                    // (the first piece under a shaft is cut off with it where that stays shut)
                    if (plan.ground.top(p.ax(), p.az()) - p.ay() < 18 || plan.ground.top(p.bx(), p.bz()) - p.by() < 18) continue;
                    out[7]++;
                    boolean open = a != 0 && b != 0 && find(a) == find(b);
                    for (double t = 0; t <= p.length() && open; t++) {   // (and not only by another way)
                        double u = p.length() == 0 ? 0 : t / p.length();
                        open = name(p.ax() + u * (p.bx() - p.ax()), p.ay() + u * (p.by() - p.ay()), p.az() + u * (p.bz() - p.az())) != 0;
                    }
                    if (!open) {
                        out[4]++;
                        closed.add(p);
                        if (p.kind() == Kind.GATE) out[10]++;
                        if (where && band == 0) System.out.println("    closed: region " + r + " " + p);
                    }
                }
                for (Mark m : net.marks) {
                    if (m.end() != End.SINK || band > 0 || ground.built(m.x() - 30, m.z() - 30, m.x() + 30, m.z() + 30) || ground.soil((int) m.x(), (int) m.z()) > 8) continue;
                    out[8]++;
                    Piece p = net.pieces.get(m.next());
                    // (shafts lean: along them, from their lower end up to the finished ground)
                    double ex = p.ax() - p.bx(), ey = Math.max(p.ay(), tops[(int) p.az() * plan.ground.size() + (int) p.ax()]) + 0.5 - p.by(), ez = p.az() - p.bz(), l = Math.sqrt(ex * ex + ey * ey + ez * ez);
                    if (!out(p.bx(), p.by(), p.bz(), ex / l, ey / l, ez / l)) shutUp(out, p, m);
                }
            }
            return out;
        }

        /** {ways from the middle of a passage to the middle of the next one, those along which a body can walk}. */
        int[] ways(CaveNet[] nets) {
            int[] out = new int[2];
            for (CaveNet net : nets)
                for (int i = 0; i < net.pieces.size(); i++) {
                    Piece p = net.pieces.get(i), q = net.next[i] < 0 ? p : net.pieces.get(net.next[i]);
                    if (p == q || p.kind() != Kind.TUBE && p.kind() != Kind.STREAM || q.kind() != Kind.TUBE && q.kind() != Kind.STREAM) continue;
                    out[0]++;
                    if (walks(p, q, 1)) out[1]++;
                }
            return out;
        }

        /** Whether a body two blocks high and one wide has room, and ground or water under or about its feet. */
        private boolean stands(int x, int y, int z) {
            return !rock(at(x, y, z)) && !rock(at(x, y + 1, z)) && (rock(at(x, y - 1, z)) || at(x, y, z) == CaveBlocks.WATER);
        }

        /** Whether one comes from the middle of a passage to the middle of the next one, up or down so many blocks at a time or swimming, and so back again. */
        boolean walks(Piece p, Piece q, int step) {
            List<int[]> todo = feet(p), goal = feet(q);
            java.util.Set<Long> seen = new java.util.HashSet<>(), there = new java.util.HashSet<>();
            for (int[] c : todo) seen.add(cell(c[0], c[1], c[2]));
            for (int[] c : goal) there.add(cell(c[0], c[1], c[2]));
            for (int k = 0; k < todo.size(); k++) {
                int x = todo.get(k)[0], y = todo.get(k)[1], z = todo.get(k)[2];
                if (there.contains(cell(x, y, z))) return true;
                for (int d = 0; d < 6; d++) {
                    int X = x + (d == 0 ? 1 : d == 1 ? -1 : 0), Z = z + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (CaveShape.aside(p, X + 0.5, Z + 0.5) > p.half() + 1 && CaveShape.aside(q, X + 0.5, Z + 0.5) > q.half() + 1) continue;
                    for (int Y = d < 4 ? y - step : d == 4 ? y + 1 : y - 1; Y <= (d < 4 ? y + step : d == 4 ? y + 1 : y - 1); Y++) {
                        if (!stands(X, Y, Z)) continue;
                        // (over the lower of the two places there must be room to step up)
                        boolean room = true;
                        for (int up = Math.min(y, Y) + 2; up < Math.max(y, Y) + 2 && room; up++) room = !rock(at(Y > y ? x : X, up, Y > y ? z : Z));
                        if (!room) continue;
                        if (seen.add(cell(X, Y, Z))) todo.add(new int[]{X, Y, Z});
                    }
                }
            }
            return false;
        }

        /**
         * On foot from the open air, a block up or down at a time or swimming, and so back again, into the caves that fall:
         * {such caves with a way in, their passages, those one gets into, shafts of more than 8 blocks in them, those with a way from over to under them}.
         */
        int[] climbs(CaveNet[] nets, int only) {
            int[] out = new int[5];
            java.util.Set<Long> been = afoot();
            for (int r = 0; r < nets.length; r++) {
                CaveNet net = nets[r];
                if (only >= 0 && r != only) continue;
                List<List<Integer>> in = new ArrayList<>();
                for (int i = 0; i < net.pieces.size(); i++) in.add(new ArrayList<>());
                for (int i = 0; i < net.pieces.size(); i++) if (net.next[i] >= 0) in.get(net.next[i]).add(i);
                for (int e = 0; e < net.pieces.size(); e++) {
                    if (net.next[e] >= 0 || net.marks.get(-1 - net.next[e]).end() != End.SUMP) continue;
                    List<Integer> cave = new ArrayList<>(List.of(e));
                    for (int k = 0; k < cave.size(); k++) cave.addAll(in.get(cave.get(k)));
                    boolean built = true;
                    for (Mark m : net.marks) if (m.end() == End.SINK && cave.contains(m.next())) built &= ground.built(m.x() - 30, m.z() - 30, m.x() + 30, m.z() + 30) || ground.soil((int) m.x(), (int) m.z()) > 8;
                    if (built) continue;
                    out[0]++;
                    // (a way in follows the ground it is dug in, which may stand higher or lower than the plan's)
                    java.util.Set<Integer> first = new java.util.HashSet<>(), under = new java.util.HashSet<>();   // (under: shut for good, below a house or thick soil)
                    for (Mark m : net.marks)
                        if (m.end() == End.SINK && cave.contains(m.next())) {
                            boolean no = ground.built(m.x() - 30, m.z() - 30, m.x() + 30, m.z() + 30) || ground.soil((int) m.x(), (int) m.z()) > 8;
                            for (int k = 0, i = m.next(); k < 3 && i >= 0; k++, i = net.next[i]) (no ? under : first).add(i);
                        }
                    under.removeAll(first);
                    for (int i : cave) {
                        Piece p = net.pieces.get(i);
                        if (under.contains(i)) continue;
                        if (first.contains(i)) {
                            out[1]++;
                            // (where the ground turned out lower than the plan's one still walks over it there, and comes in with the next)
                            int px = (int) Math.floor((p.ax() + p.bx()) / 2), pz = (int) Math.floor((p.az() + p.bz()) / 2), top = ground.top(px, pz);
                            boolean over = net.next[i] >= 0 && top <= (p.ay() + p.by()) / 2 + p.high() && rock(at(px, top - 1, pz)) && comes(been, net.pieces.get(net.next[i]));
                            for (int y = -8; y <= 8 && !over; y++) over = comes(been, new Piece(p.kind(), p.level(), p.ax(), p.ay() + y, p.az(), p.bx(), p.by() + y, p.bz(), p.half(), p.high(), p.slot(), p.lift(), p.pool()));
                            if (over) out[2]++;
                            else if (where) System.out.println("    nobody gets into the way in " + p);
                        } else if (p.kind() == Kind.SHAFT) {
                            if (p.ay() - p.by() <= 8) continue;
                            out[3]++;
                            Piece on = net.pieces.get(net.next[i]);
                            boolean over = false;
                            for (int b : in.get(i)) over |= comes(been, net.pieces.get(b));
                            if (over && comes(been, on)) out[4]++;
                        } else if (p.kind() == Kind.CANYON) {
                            out[1]++;
                            if (comes(been, p)) out[2]++;
                            else if (where) System.out.println("    nobody gets into " + p);
                        }
                    }
                }
            }
            return out;
        }

        /**
         * Trees over the ways in, from the blocks as dug: along the middle of each, a block at a time, from {@link CaveWays#OUT} blocks in front of
         * its opening to {@link CaveWays#IN} inside. {swallow holes that open into a canyon, mouths, places, those with room for a trunk within
         * four blocks of the side, those where a leaf may hang lower than three blocks over the way}
         */
        int[] keepsOff(CaveNet[] nets, CaveBlocks blocks) {
            int[] out = new int[5];
            for (int r = 0; r < nets.length; r++) {
                CaveNet net = nets[r];
                CaveWays ways = blocks.ways(r);
                for (Mark m : net.marks) {
                    if (m.end() != End.SINK || m.next() < 0 || net.pieces.get(m.next()).kind() != Kind.CANYON) continue;
                    Piece p = net.pieces.get(m.next());
                    int top = ground.top((int) Math.floor(p.ax()), (int) Math.floor(p.az()));
                    if (rock(at((int) Math.floor(p.ax()), top - 1, (int) Math.floor(p.az())))) continue;   // (left shut)
                    out[0]++;
                    double gone = 0;
                    for (int i = m.next(); i >= 0 && gone < CaveWays.IN; i = net.next[i]) {
                        Piece q = net.pieces.get(i);
                        double l = Math.hypot(q.bx() - q.ax(), q.bz() - q.az());
                        for (double t = 0; t < l && gone + t < CaveWays.IN; t++)
                            place(out, ways, q, q.ax() + t / l * (q.bx() - q.ax()), q.az() + t / l * (q.bz() - q.az()), (q.bx() - q.ax()) / l, (q.bz() - q.az()) / l, true);
                        gone += l;
                    }
                    double l = Math.hypot(p.bx() - p.ax(), p.bz() - p.az());
                    for (int t = 1; t < CaveWays.OUT; t++) place(out, ways, p, p.ax() - t / l * (p.bx() - p.ax()), p.az() - t / l * (p.bz() - p.az()), (p.bx() - p.ax()) / l, (p.bz() - p.az()) / l, false);
                }
                for (int i = 0; i < net.pieces.size(); i++) {
                    Piece p = net.pieces.get(i);
                    if (p.kind() != Kind.MOUTH || twin(net, i)) continue;
                    boolean o = net.next[i] < 0;
                    double ox = o ? p.bx() : p.ax(), oz = o ? p.bz() : p.az(), y = o ? p.by() : p.ay(), dx = ox - (o ? p.ax() : p.bx()), dz = oz - (o ? p.az() : p.bz()), l = Math.hypot(dx, dz);
                    dx /= l;
                    dz /= l;
                    // how far out it was led: up to there it is dug
                    int s = 0;
                    while (s <= 26 && !rock(middle(ox + s * dx, y, oz + s * dz)) && middle(ox + s * dx, y, oz + s * dz) != OUTSIDE) s++;
                    int back = s;   // (it may stick out of a slope: the first of it that lies in the ground must be dug)
                    while (back > s - l && middle(ox + back * dx, y, oz + back * dz) == OUTSIDE) back--;
                    if (middle(ox + s * dx, y, oz + s * dz) != OUTSIDE || rock(middle(ox + back * dx, y, oz + back * dz))) continue;   // (left shut)
                    out[1]++;
                    for (int t = 2 - CaveWays.IN; t <= CaveWays.OUT - 2; t++) if (-t < s + l - 1) place(out, ways, p, ox + (s + t) * dx, oz + (s + t) * dz, dx, dz, t < 0);
                }
            }
            return out;
        }

        private byte middle(double x, double y, double z) {
            return at((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        }

        private void place(int[] out, CaveWays ways, Piece p, double x, double z, double dx, double dz, boolean in) {
            int px = (int) Math.floor(x), pz = (int) Math.floor(z), top = ground.top(px, pz), floor = top;
            out[2]++;
            if (in) {
                // (where one stands: the lowest open block nearest to the middle line)
                double mid = CaveShape.height(p, x, z), best = 99;
                for (int y = (int) mid + 12; y > mid - 12; y--)
                    if (!rock(at(px, y, pz)) && rock(at(px, y - 1, pz)) && Math.abs(y - mid) < best) {
                        best = Math.abs(y - mid);
                        floor = y;
                    }
            }
            if (ways.lowest(px, pz) < floor + CaveWays.HEAD - 1) {   // (its floor is not quite level)
                out[4]++;
                if (where && ways.columns() > 0) System.out.println("    a leaf may hang at " + ways.lowest(px, pz) + " over " + px + ", " + pz + ", where one stands at " + floor + " on " + p);
            }
            boolean near = false;
            for (int side = -1; side <= 1; side += 2)
                for (double d = 0; d < p.half() + CaveWays.TRUNK - 0.8; d++) {
                    int tx = (int) Math.floor(x - side * d * dz), tz = (int) Math.floor(z + side * d * dx);
                    near |= ground.top(tx, tz) <= floor + CaveWays.HEAD + CaveWays.TRUNK - 1 && !ways.noTrunk(tx, tz);
                }
            if (near) {
                out[3]++;
                if (where && ways.columns() > 0) System.out.println("    a trunk may stand beside " + px + ", " + pz + ", where one stands at " + floor + " under " + top + " on " + p);
            }
        }

        boolean comes(java.util.Set<Long> been, Piece p) {
            for (int[] c : feet(p)) if (been.contains(cell(c[0], c[1], c[2]))) return true;
            return false;
        }

        /** All places in the caves where one can stand who comes in from the open air on foot. */
        java.util.Set<Long> afoot() {
            java.util.Set<Long> been = new java.util.HashSet<>();
            java.util.ArrayDeque<int[]> todo = new java.util.ArrayDeque<>();
            for (Map.Entry<Long, byte[]> e : sections.entrySet()) {
                int cx = (int) (e.getKey() & 0xfffff) * 16, cz = (int) (e.getKey() >> 20 & 0xfffff) * 16, row = ((int) (e.getKey() >> 40) - 4096) * 16;
                for (int i = 0; i < 4096; i++) {
                    int x = cx + (i & 15), y = row + (i >> 8), z = cz + (i >> 4 & 15), size = plan.ground.size();
                    if (e.getValue()[i] == CaveBlocks.ROCK || y < tops[z * size + x] - 3 || y >= tops[z * size + x] || !stands(x, y, z)) continue;
                    boolean from = false;
                    for (int d = 0; d < 12 && !from; d++) {
                        int X = x + (d % 4 == 0 ? 1 : d % 4 == 1 ? -1 : 0), Z = z + (d % 4 == 2 ? 1 : d % 4 == 3 ? -1 : 0), Y = y + d / 4 - 1;
                        from = at(X, Y, Z) == OUTSIDE && stands(X, Y, Z);
                    }
                    if (from && been.add(cell(x, y, z))) todo.add(new int[]{x, y, z});
                }
            }
            while (!todo.isEmpty()) {
                int[] c = todo.poll();
                int x = c[0], y = c[1], z = c[2];
                for (int d = 0; d < 14; d++) {
                    int k = d < 12 ? d % 4 : 4, X = x + (k == 0 ? 1 : k == 1 ? -1 : 0), Z = z + (k == 2 ? 1 : k == 3 ? -1 : 0), Y = d < 12 ? y + d / 4 - 1 : d == 12 ? y + 1 : y - 1;
                    byte b = at(X, Y, Z);
                    if (rock(b) || b == OUTSIDE || b == RIVER || !stands(X, Y, Z)) continue;
                    if (Y != y && d < 12 && rock(at(Y > y ? x : X, Math.min(y, Y) + 2, Y > y ? z : Z))) continue;
                    if (been.add(cell(X, Y, Z))) todo.add(new int[]{X, Y, Z});
                }
            }
            return been;
        }

        /** Where one comes to stand who lets go in the middle of a passage: on its own floor, or on that of another one that crosses under it. */
        private List<int[]> feet(Piece p) {
            List<int[]> out = new ArrayList<>();
            double mx = (p.ax() + p.bx()) / 2, my = (p.ay() + p.by()) / 2, mz = (p.az() + p.bz()) / 2;
            for (int x = (int) Math.floor(mx) - 1; x <= mx + 1; x++)
                for (int z = (int) Math.floor(mz) - 1; z <= mz + 1; z++) {
                    int y = (int) Math.floor(my);
                    if (rock(at(x, y, z)) || !CaveShape.open(p, x + 0.5, y + 0.5, z + 0.5)) continue;
                    while (y > my - 40 && !stands(x, y, z) && !rock(at(x, y - 1, z))) y--;
                    if (stands(x, y, z)) out.add(new int[]{x, y, z});
                }
            return out;
        }

        static long cell(int x, int y, int z) {
            return (long) (y + 65536) << 40 | (long) (z + 65536) << 20 | x + 65536;
        }

        private static boolean loose(byte b) {
            return b == CaveBlocks.EARTH || b == CaveBlocks.RUBBLE || b == CaveBlocks.GRAVEL;
        }

        /** {feet of shafts without water, those with something loose lying there, loose blocks on the middle line of the passage}. */
        int[] heaps(CaveNet[] nets) {
            int[] out = new int[3];
            for (CaveNet net : nets)
                for (int i = 0; i < net.pieces.size(); i++) {
                    Piece p = net.pieces.get(i);
                    if (p.kind() != Kind.SHAFT || net.next[i] < 0 || p.ay() - p.by() < 3) continue;
                    Piece q = net.pieces.get(net.next[i]);
                    // (a foot filled by its heap counts as well: it is the very fault looked for)
                    byte foot = at((int) Math.floor(p.bx()), (int) Math.floor(p.by()), (int) Math.floor(p.bz()));
                    if (q.kind() != Kind.TUBE && q.kind() != Kind.STREAM || !dry(foot) && !loose(foot)) continue;
                    out[0]++;
                    int loose = 0;
                    for (int y = (int) Math.floor(p.by() - q.high() - q.slot()) - 1; y <= p.by() + 3; y++)
                        for (int z = -5; z <= 5; z++)
                            for (int x = -5; x <= 5; x++) {
                                byte b = at((int) Math.floor(p.bx()) + x, y, (int) Math.floor(p.bz()) + z);
                                if (loose(b) && CaveShape.open(q, Math.floor(p.bx()) + x + 0.5, y + 0.5, Math.floor(p.bz()) + z + 0.5)) loose++;
                            }
                    if (loose >= 3) out[1]++;
                    // the first eight blocks of the way on, two blocks high
                    double gone = 0;
                    for (int k = net.next[i]; k >= 0 && gone < 8; k = net.next[k]) {
                        Piece way = net.pieces.get(k);
                        if (way.kind() != q.kind()) break;
                        for (double t = 0; t <= way.length() && gone + t <= 8; t++) {
                            double u = t / Math.max(1e-6, way.length());
                            for (int up = 0; up < 2; up++) {
                                byte b = at((int) Math.floor(way.ax() + u * (way.bx() - way.ax())), (int) Math.floor(way.ay() + u * (way.by() - way.ay())) + up, (int) Math.floor(way.az() + u * (way.bz() - way.az())));
                                if (loose(b)) out[2]++;
                            }
                        }
                        gone += way.length();
                    }
                }
            return out;
        }

        private void shutUp(int[] out, Piece p, Mark m) {
            out[5]++;
            if (!where) return;
            double x = m != null ? p.ax() : p.bx(), y = m != null ? p.ay() : p.by(), z = m != null ? p.az() : p.bz();
            StringBuilder s = new StringBuilder("    not open: " + p + " " + m + ", ground of the plan " + plan.ground.top(x, z) + ", finished ");
            for (int d = -4; d <= 28; d += 4) s.append(tops[Math.min(plan.ground.size() - 1, Math.max(0, (int) z)) * plan.ground.size() + Math.min(plan.ground.size() - 1, Math.max(0, (int) x + (m != null ? 0 : (int) Math.round(d * Math.signum(p.bx() - p.ax())))))]).append(' ');
            s.append("; upwards ");
            for (int d = -4; d <= 12; d++) s.append(at((int) Math.floor(x), (int) Math.floor(y) + d, (int) Math.floor(z))).append(' ');
            System.out.println(s);
        }

        /** Whether one comes from an end of a passage straight out to the open air (and not only by another way). */
        private boolean out(double x, double y, double z, double dx, double dy, double dz) {
            for (double s = 0; s <= 45; s++) {
                boolean open = false;
                for (int up = -1; up <= 1; up++) {
                    byte b = at((int) Math.floor(x + s * dx), (int) Math.floor(y + s * dy) + up, (int) Math.floor(z + s * dz));
                    if (b == OUTSIDE) return true;
                    open |= !rock(b);
                }
                if (!open) return false;
            }
            return false;
        }

        /** Whether a mouth has a roof of rock within a few blocks: two blocks of it over the passage, on its middle line. */
        private boolean roofed(double x, double y, double z, double dx, double dz, double high) {
            int cutting = 0;
            for (double t = 28; t > -40; t--) {   // (from outside inwards)
                int px = (int) Math.floor(x + t * dx), pz = (int) Math.floor(z + t * dz), size = plan.ground.size();
                if (px < 0 || pz < 0 || px >= size || pz >= size || tops[pz * size + px] < y + high) continue;
                if (tops[pz * size + px] - ground.soil(px, pz) >= y + high + 2) return true;
                if (++cutting > 8) return false;
            }
            return false;
        }

        /** Whether another mouth of the network comes out within 12 blocks. */
        private static boolean twin(CaveNet net, int i) {
            Piece p = net.pieces.get(i);
            boolean out = net.next[i] < 0;
            for (int j = 0; j < net.pieces.size(); j++) {
                Piece q = net.pieces.get(j);
                boolean o = net.next[j] < 0;
                if (j != i && q.kind() == Kind.MOUTH && Math.hypot((o ? q.bx() : q.ax()) - (out ? p.bx() : p.ax()), (o ? q.bz() : q.az()) - (out ? p.bz() : p.az())) < 12) return true;
            }
            return false;
        }

        private static double aside(double[] w, double x, double z) {
            double dx = w[2] - w[0], dz = w[3] - w[1], l = dx * dx + dz * dz, t = l == 0 ? 0 : Math.max(0, Math.min(1, ((x - w[0]) * dx + (z - w[1]) * dz) / l));
            return Math.hypot(x - w[0] - t * dx, z - w[1] - t * dz);
        }

        String say(int[] f) {
            return f[0] + " places where water would run, " + f[1] + " open blocks under less than " + CavePlan.ROOF + " blocks of ground, " + f[2] + " open at a house, " + f[3] + " floors of one block, " + f[11] + " loose blocks over a cave";
        }

        // ---- which open blocks hang together: number 0 is the open air

        private int find(int a) {
            while (parent[a] != a) a = parent[a] = parent[parent[a]];
            return a;
        }

        private void join(int a, int b) {
            a = find(a);
            b = find(b);
            if (a != b) parent[Math.max(a, b)] = Math.min(a, b);
        }

        private boolean open(byte b) {
            return !rock(b) && b < CaveBlocks.HANGS;
        }

        private void join() {
            number = 1;   // (0 is the open air)
            for (Map.Entry<Long, byte[]> e : sections.entrySet()) {
                int[] n = new int[4096];
                int cx = (int) (e.getKey() & 0xfffff) * 16, cz = (int) (e.getKey() >> 20 & 0xfffff) * 16, row = ((int) (e.getKey() >> 40) - 4096) * 16;
                for (int i = 0; i < 4096; i++) {
                    int x = cx + (i & 15), y = row + (i >> 8), z = cz + (i >> 4 & 15);
                    if (e.getValue()[i] == CaveBlocks.ROCK || !open(at(x, y, z))) continue;
                    if (number == parent.length) parent = Arrays.copyOf(parent, 2 * number);
                    parent[number] = number;
                    n[i] = number++;
                    if ((i & 15) > 0 && n[i - 1] > 0) join(n[i], n[i - 1]);
                    if ((i >> 4 & 15) > 0 && n[i - 16] > 0) join(n[i], n[i - 16]);
                    if (i >= 256 && n[i - 256] > 0) join(n[i], n[i - 256]);
                    if (at(x - 1, y, z) == OUTSIDE || at(x + 1, y, z) == OUTSIDE || at(x, y, z - 1) == OUTSIDE || at(x, y, z + 1) == OUTSIDE || at(x, y + 1, z) == OUTSIDE) join(n[i], 0);
                }
                names.put(e.getKey(), n);
            }
            for (Map.Entry<Long, int[]> e : names.entrySet())
                for (int d = 0; d < 3; d++) {
                    int[] a = e.getValue(), b = names.get(e.getKey() + (d == 0 ? 1L : d == 1 ? 1L << 20 : 1L << 40));
                    if (b == null) continue;
                    for (int u = 0; u < 16; u++)
                        for (int v = 0; v < 16; v++) {
                            int i = d == 0 ? u << 8 | v << 4 | 15 : d == 1 ? u << 8 | 15 << 4 | v : 15 << 8 | u << 4 | v, j = d == 0 ? i - 15 : d == 1 ? i - 240 : i - 3840;
                            if (a[i] > 0 && b[j] > 0) join(a[i], b[j]);
                        }
                }
        }

        /** The name of the nearest open block to a place, 0 if there is none within three blocks. */
        private int name(double x, double y, double z) {
            int best = 0;
            double near = 12;
            for (int py = (int) Math.floor(y) - 3; py <= y + 3; py++)
                for (int pz = (int) Math.floor(z) - 3; pz <= z + 3; pz++)
                    for (int px = (int) Math.floor(x) - 3; px <= x + 3; px++) {
                        int[] n = names.get(key(px >> 4, py >> 4, pz >> 4));
                        double d = (px + 0.5 - x) * (px + 0.5 - x) + (py + 0.5 - y) * (py + 0.5 - y) + (pz + 0.5 - z) * (pz + 0.5 - z);
                        int i = (py & 15) << 8 | (pz & 15) << 4 | px & 15;
                        if (n == null || n[i] == 0 || d >= near) continue;
                        near = d;
                        best = n[i];
                    }
            return best;
        }
    }

    /** The sections one by one, each from passages worked out anew and in another order, against all of them together. */
    private static void order(CavePlan plan, CaveNet[] nets, Finished ground, Dug all, long seed) {
        PlantedLand land = ground.land;
        CavePlan again = new CavePlan(land, land, seed, CavePlan.MANY);
        CaveBlocks other = new CaveBlocks(again, again::solve, ground);
        List<Long> keys = new ArrayList<>(all.sections.keySet());
        java.util.Collections.shuffle(keys, new java.util.Random(5));
        int wrong = 0, n = Math.min(3000, keys.size());
        for (long k : keys.subList(0, n)) {
            byte[] s = new byte[4096];
            other.column((int) (k & 0xfffff) * 16, (int) (k >> 20 & 0xfffff) * 16).section(((int) (k >> 40) - 4096) * 16, s);
            if (!Arrays.equals(s, all.sections.get(k))) wrong++;
        }
        say(wrong == 0, land.look + ": " + n + " sections worked out one by one in another order, " + wrong + " differ");
        other.without = 9;
        int found = 0;
        for (long k : keys.subList(0, n / 4)) {
            byte[] s = new byte[4096];
            other.column((int) (k & 0xfffff) * 16, (int) (k >> 20 & 0xfffff) * 16).section(((int) (k >> 40) - 4096) * 16, s);
            if (!Arrays.equals(s, all.sections.get(k))) found++;
        }
        say(found > 0, land.look + ": planted fault, sections with something left out: " + found + " of " + n / 4 + " differ");
    }
}
