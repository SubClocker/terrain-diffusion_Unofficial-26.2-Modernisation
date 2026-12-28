package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.village.building.BuildingType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** The maps of settlements: what is written is read, a damaged file is no map, an older map never replaces a newer one. */
public class TownMapCheck {
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    public static void main(String[] args) throws Exception {
        Random r = new Random(5);
        boolean same = true;
        for (int n = 0; n < 200; n++) {
            int w = 1 + r.nextInt(n < 100 ? 40 : 700), h = 1 + r.nextInt(60);
            byte[] c = new byte[w * h];
            for (int i = 0; i < c.length; ) {   // runs of all lengths, some of them longer than 127 and 16,383
                byte v = (byte) r.nextInt(9);
                for (int k = (int) Math.pow(2, r.nextDouble() * 15); k > 0 && i < c.length; k--) c[i++] = v;
            }
            same &= Arrays.equals(c, TownMap.Raster.of(0, 0, w, h, c).cells());
        }
        check("ground kept in runs comes back the same", same);

        List<String> open = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (BuildingType t : BuildingType.values()) {
            String l = new TownMap.Building(t.name(), 0, 0, 1, 1, 0).label();
            if (TownMap.use(t.name()) == null || !Character.isUpperCase(l.charAt(0)) || l.contains("_") || t.name().startsWith("MINE_") == names.add(l) && !l.equals("Mine")) open.add(t.name());
        }
        check("every building has a use and a name of its own " + open, open.isEmpty());
        boolean marks = true;
        for (BuildingType t : BuildingType.values()) {
            String m = new TownMap.Building(t.name(), 0, 0, 1, 1, 0).mark();
            TownMap.Use u = TownMap.use(t.name());
            boolean quiet = t == BuildingType.BURIAL_GROUND || t == BuildingType.OLD_CHURCH;   // (coloured as a church's, but no house where a service is held)
            marks &= (m != null) == (u == TownMap.Use.CHURCH && !quiet || u == TownMap.Use.PUBLIC || u == TownMap.Use.GUARD);
        }
        check("churches, halls, inns and watches have a symbol, nothing else", marks);
        TownMap.Building odd = new TownMap.Building("AIRPORT_TOWER", 0, 0, 1, 1, 0);
        check("a building of another version still has a name", odd.use() == null && odd.label().equals("Airport tower"));

        TownMap a = make(r, 77, 1, 120), b = make(r, 77, 2, 130);
        check("a map comes back from its bytes as it was", a.equals(TownMap.of(a.bytes())) && b.equals(TownMap.of(b.bytes())));

        Path dir = Files.createTempDirectory("townmaps");
        try {
            TownMap.open(dir);
            check("no map, no answer", TownMap.of(77) == null);
            TownMap.keep(dir, a);
            check("a map is found by the number of its settlement", a.equals(TownMap.of(77)) && TownMap.of(78) == null);
            TownMap.keep(dir, b);
            check("the map of a town that has grown replaces it", b.equals(TownMap.of(77)));
            TownMap.keep(dir, a);
            check("the older one does not come back", b.equals(TownMap.of(77)));
            Path f;
            try (var l = Files.list(dir)) {
                List<Path> all = l.toList();
                check("one file for a settlement, nothing else", all.size() == 1);
                f = all.getFirst();
            }
            byte[] good = Files.readAllBytes(f);
            int wrong = 0;
            for (int n = 0; n < 300; n++) {   // cut short, or a byte changed: no map, and never an error
                byte[] q = n % 2 == 0 ? Arrays.copyOf(good, r.nextInt(good.length)) : good.clone();
                if (n % 2 == 1) q[5 + r.nextInt(q.length - 5)] ^= (byte) (1 + r.nextInt(255));
                Files.write(f, q);
                try {
                    TownMap m = TownMap.of(77);
                    if (m != null) wrong++;
                } catch (Throwable e) {
                    if (wrong++ == 0) e.printStackTrace(System.out);
                }
            }
            check("300 damaged files end nothing", wrong == 0);
            Files.write(f, Arrays.copyOf(good, good.length / 2));   // (its version can still be read, and is the higher one)
            TownMap.keep(dir, a);
            check("a damaged map of the grown town makes room for the one planned now", a.equals(TownMap.of(77)));
            byte[] other = good.clone();
            other[0]++;
            Files.write(f, other);
            check("a file of another version of the mod is no map", TownMap.of(77) == null);
            TownMap.keep(dir, a);
            check("and is written anew", a.equals(TownMap.of(77)));
            TownMap.open(null);
            check("no world, no map", TownMap.of(77) == null);
        } finally {
            TownMap.open(null);
            try (var l = Files.walk(dir)) {
                for (Path p : l.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        System.out.println(bad == 0 ? "all passed" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static TownMap make(Random r, long id, int version, int w) {
        byte[] g = new byte[w * 90], l = new byte[50 * 40];
        for (int i = 0; i < g.length; i++) g[i] = (byte) (i / 37 % TownMap.Ground.values().length);
        for (int i = 0; i < l.length; i++) l[i] = (byte) (i / 13 % (1 + Land.Use.values().length));
        List<TownMap.Building> b = new ArrayList<>();
        BuildingType[] t = BuildingType.values();
        for (int i = 0; i < 60; i++) b.add(new TownMap.Building(t[r.nextInt(t.length)].name(), 5_000_000 + r.nextInt(400) - 200, -3_000_000 + r.nextInt(400) - 200, 5 + r.nextInt(30), 5 + r.nextInt(30), r.nextInt(4)));
        return new TownMap(id, version, 5_000_000, -3_000_000, TownMap.Raster.of(4_999_940, -3_000_045, w, 90, g), TownMap.Raster.of(4_999_900, -3_000_080, 50, 40, l), List.copyOf(b));
    }
}
