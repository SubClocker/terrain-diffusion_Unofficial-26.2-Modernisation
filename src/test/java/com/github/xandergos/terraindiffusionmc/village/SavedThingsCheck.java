package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

/**
 * Self-checking test of {@link SavedThings} (run its main; argument: a folder for the game's files, optionally one to keep the
 * lists in): in the files of a made-up coast every settlement, light, monastery, castle and road is found where it stands, also
 * before they are written; open land is not; nothing is worked out for it; damaged files are told.
 */
public final class SavedThingsCheck {
    private static final int SCALE = 8, R = 32768;
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    /** Something that stands: its middle, and blocks round it that are its own for certain. */
    private record Thing(String kind, double x, double z, double r) {
        double from(int[] b) {
            return Math.hypot(Math.max(0, Math.max(b[0] - x, x - b[2])), Math.max(0, Math.max(b[1] - z, z - b[3])));
        }
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("things"), dir = args.length > 1 ? Path.of(args[1]) : tmp.resolve("settlements");
        try {
            SettlementListCheck.game(Path.of(args[0]));
            SettlementListCheck.castles(true);
            SettlementListCheck.blocks();
            Field f = WorldScaleManager.class.getDeclaredField("currentScale");
            f.setAccessible(true);
            f.set(null, SCALE);
            WorldChangeCheck.land();
            long seed = WorldChangeCheck.seed(42);
            SettlementIndex.setForTools(SCALE, seed, 1);
            check("an empty folder holds nothing", !SavedThings.in(dir, 0, 0, R, R));
            SettlementIndex.open(dir, null);
            SettlementIndex.Placed first = SettlementIndex.in(0, 0, R, R).getFirst();
            check("what waits to be written is seen", !Files.exists(dir.resolve("r.0.0.dat")) && SavedThings.in(dir, first.x(), first.s().z(), first.x(), first.s().z()));
            WorldChangeCheck.all();
            List<Thing> all = new ArrayList<>();
            List<int[]> listed = new ArrayList<>();
            for (SettlementIndex.Placed p : SettlementIndex.in(-R / 4, -R / 4, R + R / 4, R + R / 4)) {
                SettlementIndex.Standing is = SettlementIndex.peek(p);
                SettlementIndex.Placed g = is.place();
                if (is.decided() && g == null) continue;   // (it found no place)
                if (g != null) all.add(new Thing(g.s().livelihood() == Livelihood.HARBOUR ? "port" : "settlement", g.x(), g.s().z(), g.s().radius()));
                else listed.add(new int[]{p.x(), p.s().z(), SettlementIndex.reach(p.s()) + p.s().radius()});
            }
            CoastLights.Site l = CoastLights.onGround(CoastLights.in(0, 0, R, R).stream().filter(q -> q.kind() != CoastLights.Kind.HARBOUR && CoastLights.onGround(q) != null).findFirst().orElseThrow());
            all.add(new Thing("light", l.x(), l.z(), 4));
            for (Monasteries.Monastery m : Monasteries.in(0, 0, R, R)) if (Monasteries.onGround(m) != null) all.add(new Thing("monastery", Monasteries.onGround(m).x(), Monasteries.onGround(m).z(), Monasteries.onGround(m).radius()));
            for (Castles.Castle c : Castles.in(0, 0, R, R)) if (Castles.onGround(c) != null) all.add(new Thing("castle", Castles.onGround(c).x(), Castles.onGround(c).z(), Castles.onGround(c).radius()));
            int T = Terrain.size(), tiles = 0;
            for (SettlementIndex.Placed p : SettlementIndex.in(0, 0, R, R)) for (RoadNetwork.PlacedLink q : RoadNetwork.linksOf(p.s())) {
                if (tiles >= 6) break;
                int k = q.l().xs.length / 2;
                RoadTile t = RoadTile.tile(Math.floorDiv((int) q.l().xs[k], T) * T, Math.floorDiv((int) q.l().zs[k], T) * T);
                if (t.passes.isEmpty()) continue;
                tiles++;
                for (RoadTile.Pass a : t.passes) if (a.line != null) for (int i = 0; i < a.line.n; i += 20) all.add(new Thing("road", a.line.x[i], a.line.z[i], 0));
            }
            SettlementIndex.close();

            // from here on the files alone: another world is open, and whoever asks for land is found out
            SettlementIndex.setForTools(SCALE, seed + 1, 1);
            SettlementIndex.open(null, null);
            int[] asked = {0};
            IllegalStateException not = new IllegalStateException("the land was asked for");
            SiteSurvey.source = (i, j, n) -> { asked[0]++; throw not; };
            HarbourSites.setGround((i, j, n) -> { asked[0]++; throw not; });
            Terrain.source = (i, j, n) -> { asked[0]++; throw not; };
            for (String kind : new String[]{"settlement", "port", "light", "monastery", "castle", "road"}) {
                int n = 0, found = 0;
                for (Thing t : all) if (t.kind.equals(kind)) {
                    n++;
                    int x = (int) Math.floor(t.x + 0.7 * t.r), z = (int) Math.floor(t.z + 0.7 * t.r);
                    if (SavedThings.in(dir, (int) Math.floor(t.x), (int) Math.floor(t.z), (int) Math.floor(t.x), (int) Math.floor(t.z)) && SavedThings.in(dir, x, z, x + 1, z + 1)) found++;
                }
                check("every " + kind + " is found at its middle and its edge, " + found + " of " + n, n > 0 && found == n);
            }
            int at = 0;
            for (int[] q : listed) if (SavedThings.in(dir, q[0], q[1], q[0], q[1])) at++;
            check("of the settlements that have no place yet all are found where they are listed, " + at + " of " + listed.size(), !listed.isEmpty() && at == listed.size());
            Random r = new Random(5);
            int yes = 0, no = 0, missed = 0, wide = 0;
            double most = 0;
            for (int i = 0; i < 1500; i++) {
                int a = 20 + r.nextInt(600), x = r.nextInt(R - 2000) + 1000, z = r.nextInt(R - 2000) + 1000;
                int[] b = {x, z, x + a, z + a};
                boolean in = SavedThings.in(dir, b[0], b[1], b[2], b[3]);
                double near = all.stream().mapToDouble(t -> t.from(b) - t.r).min().orElseThrow();
                boolean may = listed.stream().anyMatch(q -> Math.max(Math.max(b[0] - q[0], q[0] - b[2]), Math.max(b[1] - q[1], q[1] - b[3])) <= q[2] + 200);
                if (in) yes++; else no++;
                if (!in && near < 0) missed++;
                if (in && !may && near > 600) { wide++; most = Math.max(most, near); }
            }
            check("of 1500 boxes " + yes + " hold something, " + no + " do not; " + missed + " hold something nobody told of", missed == 0 && yes > 50 && no > 50);
            System.out.printf("     %d hold something though nothing known stands within 600 blocks (roads and lights not looked at, places not decided), at most %.0f blocks off%n", wide, most);
            long t0 = System.nanoTime(), worst = 0;
            for (int i = 0; i < 40; i++) {
                long t1 = System.nanoTime();
                SavedThings.in(dir, R * 3 + i * 700, 2000, R * 3 + 10000 + i * 700, 12000);
                SavedThings.in(dir, -9000 - i * 10, -9000, -2000, -2000);
                worst = Math.max(worst, System.nanoTime() - t1);
            }
            System.out.printf("     two boxes of 10,000 and 7,000 blocks: %.1f ms, at most %.1f ms%n", (System.nanoTime() - t0) / 40e6, worst / 1e6);
            check("the land was never asked for", asked[0] == 0);
            Thing road = all.stream().filter(t -> t.kind.equals("road")).findFirst().orElseThrow();
            int side = RoadBook.regionBlocks(), x = (int) Math.floor(road.x), z = (int) Math.floor(road.z);
            for (String name : new String[]{"r.0.0.dat", "l.0.0.dat", "m.0.0.dat", "c.0.0.dat", "w." + Math.floorDiv(x, side) + "." + Math.floorDiv(z, side) + ".dat"}) {
                Path p = dir.resolve(name);
                byte[] was = Files.readAllBytes(p), b = was.clone();
                b[b.length / 2] ^= 5;
                Files.write(p, b);
                int[] q = free(dir, r, all, name.startsWith("w") ? x : -1, z);
                check("a damaged " + name + " is told, whole again it is read", q == null || told(dir, q) && restored(p, was, dir, q));
                b = was.clone();
                b[7]++;
                java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                crc.update(b, 0, b.length - 8);
                java.nio.ByteBuffer.wrap(b).putLong(b.length - 8, crc.getValue());
                Files.write(p, b);
                check(name + " of another form " + (name.startsWith("w") ? "is told" : "does not count"), q == null || told(dir, q) == name.startsWith("w"));
                Files.write(p, was);
            }
            Thing port = all.stream().filter(t -> t.kind.equals("port")).findFirst().orElseThrow();
            System.out.printf("     a port stands at %.0f %.0f, its land %.0f blocks round it; lists of a world at scale %d%n", port.x, port.z, port.r, SCALE);
        } finally {
            SettlementIndex.close();
            try (Stream<Path> s = Files.walk(tmp)) {
                for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** A box in which nothing is, so that all files round it are read; round (x, z) where x is given. */
    private static int[] free(Path dir, Random r, List<Thing> all, int x, int z) {
        for (int i = 0; i < 4000; i++) {
            int a = x >= 0 ? x + r.nextInt(3000) - 1500 : 2000 + r.nextInt(R - 4000), b = x >= 0 ? z + r.nextInt(3000) - 1500 : 2000 + r.nextInt(R - 4000);
            if (all.stream().noneMatch(t -> Math.hypot(t.x - a, t.z - b) < t.r + 700)) return new int[]{a, b, a + 10, b + 10};
        }
        return null;
    }

    private static boolean told(Path dir, int[] q) {
        try {
            SavedThings.in(dir, q[0], q[1], q[2], q[3]);
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private static boolean restored(Path p, byte[] was, Path dir, int[] q) throws IOException {
        Files.write(p, was);
        return !told(dir, q);
    }

    private SavedThingsCheck() {
    }
}
