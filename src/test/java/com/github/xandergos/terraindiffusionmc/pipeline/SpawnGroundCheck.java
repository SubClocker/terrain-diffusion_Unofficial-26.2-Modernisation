package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntBinaryOperator;

/**
 * Where a new world begins, over made-up ground: on the one level place of a steep land, in the clearing of a forest, never in
 * water or a mire, nowhere at all where there is nothing to walk on. What is found is walked here once more by other means.
 */
public final class SpawnGroundCheck {
    private static final int N = 256, X0 = 5120, Z0 = -2560;
    private static int failed, compared;

    public static void main(String[] args) {
        IntBinaryOperator steep = (c, r) -> 300 + 2 * c, flat = (c, r) -> 300;
        short meadow = TDBiome.SUBALPINE_MEADOW.id(), bog = TDBiome.PEAT_BOG.id();

        SpawnGround.Place p = SpawnGround.best(tile(flat, meadow, null), X0, Z0, null, m -> m, false);
        must(p != null && p.good() && p.ways() == 8 && p.relief() == 0, "a level meadow: " + p);
        must(SpawnGround.best(tile(steep, meadow, null), X0, Z0, null, m -> m, false) == null, "a slope of two blocks a block has no place");
        must(SpawnGround.best(tile(flat, bog, null), X0, Z0, null, m -> m, false) == null, "a mire has no place");
        short wet = TDBiome.WET_MEADOW.id();
        must(SpawnGround.best(tile(flat, wet, null), X0, Z0, null, m -> m, false) == null, "land full of pools has no place as long as there is hope for a better one");
        p = SpawnGround.best(tile(flat, wet, null), X0, Z0, null, m -> m, true);
        must(p != null && p.good(), "it has one when there is none: " + p);
        must(SpawnGround.best(tile(flat, meadow, (c, r) -> 1), X0, Z0, null, m -> m, false) == null, "a lake has no place");
        must(SpawnGround.best(tile((c, r) -> 0, meadow, null), X0, Z0, null, m -> m, false) == null, "the sea has no place");

        // one terrace of 60 blocks in a steep land
        IntBinaryOperator terrace = (c, r) -> c >= 150 && c < 210 && r >= 40 && r < 100 ? 500 : 300 + 2 * c;
        p = SpawnGround.best(tile(terrace, meadow, null), X0, Z0, null, m -> m, false);
        must(p != null && p.x() - X0 >= 150 && p.x() - X0 < 210 && p.z() - Z0 >= 40 && p.z() - Z0 < 100, "the terrace: " + p);
        must(p != null && walked(terrace, p, null) >= SpawnGround.WAYS, "walked there by other means");

        // a dense forest, a trunk on each 3 x 3 blocks, with a clearing of 30 blocks around (90, 170)
        SpawnGround.Trunks forest = (cx, cz) -> trunks(cx, cz, 3, 90, 170, 30);
        p = SpawnGround.best(tile(flat, meadow, null), X0, Z0, forest, m -> m, false);
        must(p != null && p.good() && Math.hypot(p.x() - X0 - 90, p.z() - Z0 - 170) < 20, "the clearing: " + p);
        must(p != null && walked(flat, p, forest) >= SpawnGround.WAYS, "walked out of it by other means");
        p = SpawnGround.best(tile(flat, meadow, null), X0, Z0, (cx, cz) -> trunks(cx, cz, 3, 0, 0, 0), m -> m, false);
        must(p == null || !p.good(), "a dense forest without a clearing is no good place: " + p);
        p = SpawnGround.best(tile(flat, meadow, null), X0, Z0, (cx, cz) -> trunks(cx, cz, 11, 0, 0, 0), m -> m, false);
        must(p != null && p.good() && p.trunks() > 0, "a light forest is one: " + p);
        // (what a fault would look like: a place in the dense forest is told from one in the clearing)
        must(walked(flat, new SpawnGround.Place(X0 + 201, Z0 + 61, 8, 0, 0), (cx, cz) -> trunks(cx, cz, 1, 0, 0, 0)) == 0, "planted: nobody walks where trunk stands beside trunk");

        pools();
        far();
        System.out.println(failed == 0 && compared > 0 ? "PASS" : "FAIL: " + failed);
        if (failed > 0 || compared == 0) System.exit(1);
    }

    /** The list of lands full of pools against the features that dig them: whatever covers a twentieth of the ground or more (the noise over 0.5) is on it, or is wet land anyway, and nothing else. */
    private static void pools() {
        Path root = Path.of("src/main/resources/data/terrain-diffusion-mc/worldgen/configured_feature");
        java.util.Set<TDBiome> dug = java.util.EnumSet.noneOf(TDBiome.class);
        int read = 0;
        try (var files = Files.walk(root)) {
            for (Path f : (Iterable<Path>) files.filter(q -> q.toString().endsWith(".json"))::iterator) {
                JsonObject o = JsonParser.parseString(Files.readString(f)).getAsJsonObject();
                if (!o.get("type").getAsString().equals("terrain-diffusion-mc:surface_pools")) continue;
                read++;
                JsonObject c = o.getAsJsonObject("config");
                if (c.get("threshold").getAsFloat() > 0.5f) continue;
                String name = c.get("biome").getAsString().replace("terrain-diffusion-mc:", "");
                for (TDBiome b : TDBiome.values()) if (b.path.equals(name)) dug.add(b);
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        StringBuilder wrong = new StringBuilder();
        for (TDBiome b : TDBiome.values()) if (SpawnGround.pools(b) ? !dug.contains(b) : dug.contains(b) && !SpawnGround.poor(b)) wrong.append(' ').append(b);
        must(read > 40 && dug.size() > 15 && wrong.isEmpty(), read + " features dig pools, in " + dug.size() + " lands a twentieth of the ground and more; on the wrong side of the list:" + (wrong.isEmpty() ? " none" : wrong));
    }

    /** The far tile: steep land, with a level place in open country, a nearer one in a forest, a lake and a mire that are level too. */
    private static void far() {
        int n = FarGround.SIDE;
        float[] m = new float[n * n];
        byte[] b = new byte[n * n], share = new byte[n * n];
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                int p = r * n + c;
                m[p] = 200 + 20 * c;
                b[p] = (byte) TDBiome.SUBALPINE_MEADOW.id();
                if (in(c, r, 100, 100)) level(m, b, p, TDBiome.BOREAL_FOREST);
                if (in(c, r, 150, 110)) level(m, b, p, TDBiome.HEATHLAND);
                if (in(c, r, 130, 100)) level(m, b, p, TDBiome.PEAT_BOG);
                if (in(c, r, 100, 130)) level(m, b, p, TDBiome.WET_MEADOW);
                if (in(c, r, 120, 130)) {
                    level(m, b, p, TDBiome.HEATHLAND);
                    share[p] = (byte) 255;
                }
            }
        }
        FarTile t = new FarTile(1, n, m, new FarTile.Water(share, new short[n * n]), new int[n * n], b, null);
        List<int[]> l = SpawnGround.level(t, 115, 105, 4, false);
        StringBuilder s = new StringBuilder();
        for (int[] o : l) s.append(Arrays.toString(o));
        must(l.size() >= 2 && in(l.get(0)[0], l.get(0)[1], 150, 110) && l.stream().anyMatch(o -> in(o[0], o[1], 100, 100))
                && l.stream().allMatch(o -> in(o[0], o[1], 150, 110) || in(o[0], o[1], 100, 100)), "level points of the far tile, open country before the forest, no lake and no mire: " + s);
        must(SpawnGround.level(t, 115, 105, 4, true).stream().anyMatch(o -> in(o[0], o[1], 100, 130)), "the wet meadow is among them when it has to be");
        Arrays.fill(b, (byte) TDBiome.ICE_SHEET.id());
        must(SpawnGround.level(t, 115, 105, 4, false).isEmpty(), "nothing on an ice sheet");
    }

    private static boolean in(int c, int r, int c0, int r0) {
        return Math.abs(c - c0) <= 6 && Math.abs(r - r0) <= 6;
    }

    private static void level(float[] m, byte[] b, int p, TDBiome of) {
        m[p] = 900;
        b[p] = (byte) of.id();
    }

    private static LocalTerrainProvider.HeightmapData tile(IntBinaryOperator h, short biome, IntBinaryOperator wet) {
        short[][] m = new short[N][N], b = new short[N][N], w = new short[N][N];
        for (int r = 0; r < N; r++) {
            for (int c = 0; c < N; c++) {
                m[r][c] = (short) h.applyAsInt(c, r);
                b[r][c] = biome;
                w[r][c] = wet == null ? LocalTerrainProvider.HeightmapData.NO_WATER : (short) (m[r][c] + wet.applyAsInt(c, r));
            }
        }
        return new LocalTerrainProvider.HeightmapData(m, b, null, w, N, N);
    }

    /** A trunk on every {@code apart}-th block both ways, none within {@code open} blocks of a tile's column. */
    private static List<int[]> trunks(int cx, int cz, int apart, int c, int r, int open) {
        List<int[]> l = new ArrayList<>();
        for (int z = cz * 16; z < cz * 16 + 16; z++) {
            for (int x = cx * 16; x < cx * 16 + 16; x++) {
                if (Math.floorMod(x, apart) == 0 && Math.floorMod(z, apart) == 0 && Math.hypot(x - X0 - c, z - Z0 - r) >= open) l.add(new int[]{x, z});
            }
        }
        return l;
    }

    /** Somebody walks in quarter blocks, half a block to either side of him counts: the ways of the eight on which he gets 20 blocks far. */
    private static int walked(IntBinaryOperator h, SpawnGround.Place p, SpawnGround.Trunks trunks) {
        compared++;
        int free = 0;
        for (int d = 0; d < 8; d++) {
            double a = Math.toRadians(45 * d), x = p.x() + 0.5, z = p.z() + 0.5;
            boolean stopped = false;
            int y = h.applyAsInt(p.x() - X0, p.z() - Z0);
            for (int s = 0; s < 80 && !stopped; s++) {
                x += 0.25 * Math.cos(a);
                z += 0.25 * Math.sin(a);
                int bx = (int) Math.floor(x), bz = (int) Math.floor(z), now = h.applyAsInt(bx - X0, bz - Z0);
                stopped = now - y > 1 || y - now > 1;
                y = now;
                if (trunks != null) for (int[] t : trunks.in(bx >> 4, bz >> 4)) stopped |= Math.abs(t[0] + 0.5 - x) < 0.8 && Math.abs(t[1] + 0.5 - z) < 0.8;
            }
            if (!stopped) free++;
        }
        return free;
    }

    private static void must(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failed++;
    }
}
