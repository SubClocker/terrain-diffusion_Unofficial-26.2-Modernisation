package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;

/**
 * Self-checking test (run its main with a game folder that holds the terrain models; only their settings are read): the roads
 * and streets kept with a world, on made-up land with small streams. A world is made, closed and opened again without any
 * ground to read; then with other ground, as after an update of the mod; then with damaged files.
 */
public final class RoadBookCheck {
    private static final int AROUND = 2;
    private static int fails;
    private static short biome;
    private static volatile boolean noGround;
    private static volatile int asked;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) fails++;
    }

    private static void ground(SettlementIndex.Settlement s, int seed, int up) {
        BrookLand land = new BrookLand(s.x(), s.z(), seed, Math.toRadians(90), 2.5, 70 + up, 1);
        Terrain.source = (tx, tz, n) -> {
            if (noGround) {
                asked++;
                throw new IllegalStateException("ground is asked for");
            }
            return land.tile(tx, tz, n, biome);
        };
        Country.source = (x, z) -> BrookLand.sheet(land::at, x, z);
    }

    private static void open(Path dir) {
        TownMap.open(dir == null ? null : dir.resolve("maps"));
        SettlementIndex.open(dir == null ? null : dir.resolve("list"), null);
    }

    private static void close() {
        SettlementIndex.close();
        TownMap.open(null);
    }

    private static List<int[]> tiles(SettlementIndex.Settlement s) {
        int T = Terrain.size();
        List<int[]> l = new ArrayList<>();
        for (int j = -AROUND; j <= AROUND; j++) for (int i = -AROUND; i <= AROUND; i++) l.add(new int[]{(Math.floorDiv(s.x(), T) + i) * T, (Math.floorDiv(s.z(), T) + j) * T});
        return l;
    }

    /** What those who travel are told of the land, asked again until the answers stay the same. */
    private static Map<String, RoadBook.Tile> told(SettlementIndex.Settlement s) throws InterruptedException {
        Map<String, RoadBook.Tile> m = new HashMap<>();
        for (int k = 0; k < 15; k++) {
            for (int[] t : tiles(s)) {
                RoadBook.Tile r = RoadBook.peek(t[0] + 5, t[1] + 9);
                if (r != null) m.put(t[0] + " " + t[1], r);
            }
            RoadBook.place(s);
            Thread.sleep(50);
        }
        return m;
    }

    private static SettlementIndex.Settlement find(int n) {
        List<SettlementIndex.Placed> all = new ArrayList<>(SettlementIndex.inland(-12000, -12000, 12000, 12000));
        all.sort(Comparator.<SettlementIndex.Placed>comparingInt(p -> Math.abs(p.s().buildings() - n)).thenComparingLong(p -> Math.abs((long) p.s().x()) + Math.abs(p.s().z())));
        for (SettlementIndex.Placed p : all) {
            SettlementIndex.Placed q = SettlementIndex.onGround(p);
            if (q != null) return q.s();
        }
        throw new IllegalStateException("no settlement");
    }

    /** The largest distances between two forms of a line: {to the side, in height, in half width, samples on a bridge in one alone}. */
    private static double[] apart(double[][] a, double[][] b) {
        double[] o = new double[4], sa = lengths(a), sb = lengths(b);
        for (int i = 0, k = 0; i < sa.length; i++) {
            double at = sa[i] / sa[sa.length - 1] * sb[sb.length - 1];
            while (k < sb.length - 2 && sb[k + 1] <= at) k++;
            double u = Math.max(0, Math.min(1, (at - sb[k]) / Math.max(1e-6, sb[k + 1] - sb[k])));
            double[] p = new double[4];
            for (int c = 0; c < 4; c++) p[c] = (c == 3 ? Math.abs(b[c][k]) : b[c][k]) * (1 - u) + (c == 3 ? Math.abs(b[c][k + 1]) : b[c][k + 1]) * u;
            o[0] = Math.max(o[0], Math.hypot(p[0] - a[0][i], p[1] - a[1][i]));
            o[1] = Math.max(o[1], Math.abs(p[2] - a[2][i]));
            o[2] = Math.max(o[2], Math.abs(p[3] - Math.abs(a[3][i])));
            if (a[3][i] < 0 != b[3][u < 0.5 ? k : k + 1] < 0) o[3]++;
        }
        return o;
    }

    private static double[] lengths(double[][] p) {
        double[] s = new double[p[0].length];
        for (int i = 1; i < s.length; i++) s[i] = s[i - 1] + Math.hypot(p[0][i] - p[0][i - 1], p[1][i] - p[1][i - 1]);
        return s;
    }

    private static double[][] line(Route q) {
        double[] half = new double[q.n];
        for (int i = 0; i < q.n; i++) half[i] = q.spanAt(i) != null ? -q.halfAt(i) : q.halfAt(i);
        return new double[][]{q.x, q.z, q.y, half};
    }

    /** Compares two answers for the same land; returns a text of the first difference, or null. */
    private static String same(Map<String, RoadBook.Tile> was, Map<String, RoadBook.Tile> now, double[] worst) {
        for (Map.Entry<String, RoadBook.Tile> e : was.entrySet()) {
            RoadBook.Tile a = e.getValue(), b = now.get(e.getKey());
            if (a.passes().isEmpty()) continue;
            if (b == null) return "nothing at " + e.getKey();
            if (a.passes().size() != b.passes().size() || !new HashSet<>(a.inns()).equals(new HashSet<>(b.inns()))) return "other roads or inns at " + e.getKey();
            for (int i = 0; i < a.passes().size(); i++) {
                RoadTile.Pass p = a.passes().get(i), q = b.passes().get(i);
                if (p.link().key != q.link().key || p.pl.shiftX() != q.pl.shiftX() || Math.abs(p.arc0 - q.arc0) > 0.01 || Math.abs(p.arc1 - q.arc1) > 0.01 || (p.line == null) != (q.line == null)) return "another road at " + e.getKey();
                if (p.line == null) continue;
                double[] d = apart(line(p.line), line(q.line));
                for (int k = 0; k < 4; k++) worst[k] = Math.max(worst[k], d[k]);
            }
        }
        return null;
    }

    private static String how(double[] w) {
        return String.format(Locale.ROOT, "%.3f blocks to the side, %.3f in height, %.2f in half width, %d samples at the ends of bridges", w[0], w[1], w[2], (int) w[3]);
    }

    /** A line far out in a large world, there and back. */
    private static void far() throws IOException {
        double[][] p = new double[4][400];
        for (int i = 0; i < 400; i++) {
            p[0][i] = 19_000_000.3 + 90 * Math.sin(i / 90.0);
            p[1][i] = -12_345_678.9 + 90 * Math.cos(i / 90.0) + i / 40.0;
            p[2][i] = 5_000 + Math.round(6 * Math.sin(i / 30.0)) / 2.0;
            p[3][i] = i > 200 && i < 214 ? -2.5 : 2.5;
        }
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        RoadBook.line(new java.io.DataOutputStream(b), p[0], p[1], p[2], p[3]);
        double[][] q = RoadBook.line(new java.io.DataInputStream(new java.io.ByteArrayInputStream(b.toByteArray())), false);
        double[] d = apart(p, q);
        Route r = Route.standing(q[0], q[1], q[2], q[3]);
        int over = 0;
        for (int i = 0; i < r.n; i++) if (r.spanAt(i) != null) over++;
        check(r.spans.size() == 1 && Math.abs(over / (double) r.n - 13 / 400.0) < 0.01, "with its bridge of " + over + " samples of " + r.n);
        check(d[0] < 0.15 && d[1] < 0.3 && d[2] < 0.35 && d[3] <= 2, "19,000,000 blocks from the middle of the world, in steps of half a block: " + b.size() + " bytes for 400 blocks, back within " + how(d));
    }

    private static void run(Path tmp) throws Exception {
        Path dir = tmp.resolve("world");
        open(dir);
        SettlementIndex.Settlement s = find(24);
        ground(s, 1, 0);
        for (int[] t : tiles(s)) RoadTile.tile(t[0], t[1]);
        SettlementPlan plan = SettlementPlanner.plan(s);
        Map<String, RoadBook.Tile> was = told(s);
        int roads = 0, bridges = 0, inns = 0, none = 0;
        double length = 0;
        for (RoadBook.Tile t : was.values()) {
            inns += t.inns().size();
            for (RoadTile.Pass p : t.passes()) {
                roads++;
                if (p.line == null) none++;
                else {
                    bridges += p.line.spans.size();
                    length += p.line.length();
                }
            }
        }
        check(roads > 3 && !plan.rejected && plan.streets.size() > 2, String.format(Locale.ROOT, "a place of %d houses with %d streets and %d squares; %d roads in the tiles round it (%d could not be built), %.0f blocks, %d bridges, %d inns", plan.placedBuildings, plan.streets.size(), plan.squares.size(), roads, none, length, bridges, inns));
        check(RoadBook.place(s) == plan, "as long as the world is open the plan itself is used");
        close();
        long bytes = 0;
        try (Stream<Path> f = Files.list(dir.resolve("list"))) {
            for (Path p : f.toList()) if (p.getFileName().toString().startsWith("w.")) bytes += Files.size(p);
        }
        check(bytes > 0, "written down when the world is closed: " + bytes + " bytes");

        // opened again: no ground may be asked for
        noGround = true;
        open(dir);
        check(RoadBook.place(s) == null, "a settlement of a world that is closed is not looked up in another one");
        s = SettlementIndex.listed(s.id());
        Map<String, RoadBook.Tile> now = told(s);
        double[] w = new double[4];
        String d = same(was, now, w);
        check(d == null && w[0] < 0.15 && w[1] < 0.1 && w[2] < 0.35 && w[3] <= 2 * bridges, "the world opened again: the same roads" + (d == null ? ", within " + how(w) : ": " + d));
        SettlementPlan p = RoadBook.place(s);
        check(p != null && p != plan && SettlementPlanner.peek(s.id()) == null, "the place is known without being planned");
        if (p != null) {
            check(p.name.equals(plan.name) && p.centreX == plan.centreX && p.centreZ == plan.centreZ && p.centreY == plan.centreY && p.coreRadius == plan.coreRadius && p.radius == plan.radius && p.entries == plan.entries, "with its name, middle and size");
            check(p.palette.wood().equals(plan.palette.wood()) && p.palette.arid() == plan.palette.arid() && p.palette.cold() == plan.palette.cold(), "with the wood of its land, " + p.palette.wood());
            check(RoadBook.rests(p).equals(RoadBook.rests(plan)), "with its " + RoadBook.rests(plan).size() + " inns and taverns");
            double[] v = new double[4];
            boolean ok = p.streets.size() == plan.streets.size();
            for (int i = 0; ok && i < p.streets.size(); i++) {
                SettlementPlan.Street a = plan.streets.get(i), b = p.streets.get(i);
                ok = a.link() == b.link() && a.rank() == b.rank() && a.age() == b.age();
                double[] e = apart(new double[][]{a.xs(), a.zs(), a.ys(), new double[a.xs().length]}, new double[][]{b.xs(), b.zs(), b.ys(), new double[b.xs().length]});
                for (int k = 0; k < 4; k++) v[k] = Math.max(v[k], e[k]);
            }
            check(ok && v[0] < 0.15 && v[1] < 0.1, "with its " + plan.streets.size() + " streets, within " + how(v));
            int other = 0, all = 0;
            for (int z = plan.gz0; z < plan.gz0 + plan.gh; z++) for (int x = plan.gx0; x < plan.gx0 + plan.gw; x++) {
                if (plan.kindAt(x, z) != Layout.STREET && plan.kindAt(x, z) != Layout.SQUARE && plan.kindAt(x, z) != Layout.BRIDGE) continue;
                all++;
                if (p.kindAt(x, z) != plan.kindAt(x, z)) other++;
            }
            check(all > 100 && other == 0, "with the ground of its streets, squares and bridges: " + all + " columns, " + other + " otherwise");
            // (they are read off the map of the settlement: a street across a square makes two of it)
            ok = true;
            for (SettlementPlan.Square a : plan.squares) ok &= p.squares.stream().anyMatch(b -> inside(a, b.x() + 0.5, b.z() + 0.5) && Math.abs(a.y() - b.y()) <= 2);
            double was1 = plan.squares.stream().mapToInt(SettlementPlan.Square::area).sum(), now1 = p.squares.stream().mapToInt(SettlementPlan.Square::area).sum();
            check(ok && Math.abs(was1 - now1) < 0.15 * was1, "with its squares " + squares(p) + ", planned " + squares(plan));
        }
        check(asked == 0, "no ground was asked for: " + asked);
        close();

        // after an update of the mod that lays the roads otherwise
        noGround = false;
        ground(s, 1, 3);
        open(dir);
        s = SettlementIndex.listed(s.id());
        for (int[] t : tiles(s)) RoadTile.tile(t[0], t[1]);
        SettlementPlan newer = SettlementPlanner.plan(s);
        int moved = 0;
        for (int[] t : tiles(s)) for (RoadTile.Pass q : RoadTile.tile(t[0], t[1]).passes) {
            RoadBook.Tile o = was.get(t[0] + " " + t[1]);
            for (RoadTile.Pass r : o == null ? List.<RoadTile.Pass>of() : o.passes()) if (r.link().key == q.link().key && r.line != null && q.line != null && Math.abs(r.line.y[0] - q.line.y[0]) > 1) moved++;
        }
        w = new double[4];
        d = same(was, told(s), w);
        check(moved > 0 && d == null && w[1] < 0.1, "roads that would be laid otherwise now (" + moved + " of them): those that stand are told" + (d == null ? ", within " + how(w) : ": " + d));
        p = RoadBook.place(s);
        check(p != null && p.centreY == plan.centreY && !newer.rejected && newer.centreY != plan.centreY, "and the place that stands: " + (p == null ? "none" : p.centreY + ", planned now " + (newer.rejected ? "not at all: " + newer.reason : "at " + newer.centreY)));
        close();
        noGround = true;
        open(dir);
        s = SettlementIndex.listed(s.id());
        w = new double[4];
        d = same(was, told(s), w);
        check(d == null && w[1] < 0.1, "they are not written over");
        close();

        // damaged files
        for (int k = 0; k < 4; k++) {
            Path to = tmp.resolve("damaged" + k);
            Files.createDirectories(to.resolve("list"));
            try (Stream<Path> f = Files.list(dir.resolve("list"))) {
                for (Path q : f.toList()) {
                    byte[] b = Files.readAllBytes(q);
                    if (q.getFileName().toString().startsWith("w.")) switch (k) {
                        case 0 -> b = Arrays.copyOf(b, b.length / 2);
                        case 1 -> b[b.length / 3] ^= 5;
                        case 2 -> b[7]++;   // (another form)
                        default -> b = new byte[0];
                    }
                    Files.write(to.resolve("list").resolve(q.getFileName().toString()), b);
                }
            }
            noGround = true;
            open(to);
            s = SettlementIndex.listed(s.id());
            boolean nothing = told(s).values().stream().allMatch(t -> t.passes().isEmpty()) && RoadBook.place(s) == null;
            boolean again = true;
            if (k == 0) {
                noGround = false;
                for (int[] t : tiles(s)) RoadTile.tile(t[0], t[1]);
                SettlementPlan made = SettlementPlanner.plan(s);
                again = told(s).values().stream().anyMatch(t -> !t.passes().isEmpty()) && RoadBook.place(s) == made;
            }
            close();
            check(nothing && again, new String[]{"half a file", "a changed file", "a file of another form", "an empty file"}[k] + ": nobody travels there" + (nothing ? "" : " (NOT SO)") + (k > 0 ? "" : " until the land is made again" + (again ? "" : " (NOT SO)")));
        }
        // entries that are damaged in a file that is not
        noGround = false;
        SettlementIndex.open(null, null);
        byte[] b = RoadBook.bytes(RoadBook.Tile.of(RoadTile.tile(tiles(s).get(12)[0], tiles(s).get(12)[1])));
        int thrown = 0, hung = 0;
        for (int i = 0; i < b.length; i++) for (int bit = 0; bit < 8; bit += 3) {
            byte[] c = b.clone();
            c[i] ^= (byte) (1 << bit);
            long t = System.nanoTime();
            try {
                RoadBook.tile(c, tiles(s).get(12)[0], tiles(s).get(12)[1]);
            } catch (IOException | RuntimeException e) {
                thrown++;
            }
            if (System.nanoTime() - t > 1_000_000_000L) hung++;
        }
        check(hung == 0, b.length * 3 + " damaged entries: " + thrown + " refused, none takes a second or all memory");
    }

    private static boolean inside(SettlementPlan.Square q, double x, double z) {
        java.awt.geom.Path2D.Double p = new java.awt.geom.Path2D.Double();
        p.moveTo(q.xs()[0], q.zs()[0]);
        for (int i = 1; i < q.xs().length; i++) p.lineTo(q.xs()[i], q.zs()[i]);
        p.closePath();
        return p.contains(x, z);
    }

    private static Set<String> squares(SettlementPlan p) {
        Set<String> l = new java.util.TreeSet<>();
        for (SettlementPlan.Square q : p.squares) l.add(q.area() + " at " + q.y());
        return l;
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();
        SettlementListCheck.game(Path.of(args[0]));
        SiteSurvey.source = (i, j, n) -> {
            float[][] d = new float[6][n * n];
            Arrays.fill(d[0], 100);
            Arrays.fill(d[1], 95);
            Arrays.fill(d[2], 90);
            Arrays.fill(d[4], -1);
            return d;
        };
        SiteSearch.setGround((i, j, n, c) -> {
            float[] e = new float[n * n];
            Arrays.fill(e, 100);
            return new SiteSearch.Land(e, null);
        });
        Trades.rock = (x, z) -> y -> Blocks.STONE.defaultBlockState();
        var scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, 4);
        SettlementIndex.setForTools(4, 11, 1.0);
        SiteClimate.setSource((i, j) -> new float[]{100, 11.65f, 778, 560, 30});
        for (int i = 1; i < 0x3FFF; i++) {
            TDBiome b = TDBiome.byId(i);
            if (b != null && b.path.equals("temperate_deciduous_forest")) biome = (short) i;
        }
        far();
        Path tmp = Files.createTempDirectory("roads");
        try {
            run(tmp);
        } finally {
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
