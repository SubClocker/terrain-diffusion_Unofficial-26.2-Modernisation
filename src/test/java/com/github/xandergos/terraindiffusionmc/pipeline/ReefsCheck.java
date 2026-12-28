package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.*;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Checks the atolls of a planet ({@link Reefs}): the rule gives the volcanoes it was tested with their rings, a world without reefs is told and
 * given what it was before, the ground is the same from every window and in every tile, islets stand at least one block over the
 * water at every scale, and the lagoon is open to the sea. No game and no terrain models needed ({@link StandInModels}).
 *
 * <p>What the terrain models know of the heights of the Earth shapes a planet too. With the round numbers of the stand-ins another planet comes out than with
 * the file of the real ones, {@code pipeline_data.json}; the volcanoes the rule was tried on are those of the real one, so put it into the folder's
 * {@code terrain-diffusion-models} to have them looked at (they were all right on 28 December 2026: 64 of 64).
 *
 * <p>Arguments: a folder for the game's files.
 */
public final class ReefsCheck {
    /** A planet of Earth's kind whose volcanoes the rule was tried on before it was written in Java: so many atolls, and one of them. */
    static final long SEED = 1669759442707265981L;
    private static final int ATOLLS = 64, ATOLLS_ROUND = 20;
    private static final double COL = 126.51, ROW = 203.74, RING = 3407, SUNK = 643.3, FLOOR = -5817.1;

    private static int bad;
    private static Path game;

    private ReefsCheck() {
    }

    private static void is(boolean ok, String what, Object... v) {
        if (!ok) bad++;
        System.out.println((ok ? "ok   " : "BAD  ") + String.format(Locale.ROOT, what, v));
    }

    /** Everything a world needs without the game: stand-ins for the models, and a folder of its own. */
    static void prepare(Path dir) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        game = dir;
        StandInModels.files(dir);
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method m = fl.getDeclaredMethod("setGameDir", Path.class);
        m.setAccessible(true);
        m.invoke(loader, dir);
        Field f = fl.getDeclaredField("configDir");
        f.setAccessible(true);
        f.set(loader, dir.resolve("config"));
        StandInModels.use();
        PipelineModels.load();
    }

    static WorldPipeline open(boolean reefs, int scale) throws Exception {
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, scale);
        HeightConverter.clearWorldLimits();
        WorldRivers.set(true);
        WorldTerrain.set(WorldTerrain.CURRENT);
        WorldRelief.set(WorldRelief.CURRENT);
        WorldBiomes.set(WorldBiomes.CURRENT);
        WorldGround.set(WorldGround.CURRENT);
        WorldCoast.set(WorldCoast.CURRENT);
        WorldSeaIce.set(WorldSeaIce.CURRENT);
        WorldDesert.set(WorldDesert.CURRENT);
        WorldFalls.set(WorldFalls.CURRENT);
        FeatureVersions.applyNew();
        WorldTectonics.set(WorldTectonics.PLATES);
        WorldReefs.set(reefs ? WorldReefs.ATOLLS : WorldReefs.NONE);
        ContinentSize.set(ContinentSize.EARTH);
        WorldPlanet.set(WorldPlanet.V1, ContinentSize.EARTH, scale);
        KeptPlanet.open(game.resolve("world"), SEED);   // (the same map every time, as in a world that is opened again)
        LocalTerrainProvider.startWorld(SEED);
        Field pf = LocalTerrainProvider.class.getDeclaredField("pipeline");
        pf.setAccessible(true);
        return (WorldPipeline) pf.get(LocalTerrainProvider.getInstance());
    }

    static Reefs.Site site(WorldPipeline p) {
        Reefs.Site best = null;
        for (Reefs.Site s : p.planet().atolls)
            if (Math.abs(s.col() - 128 - COL * 256) < 4 && Math.abs(s.row() - 128 - ROW * 256) < 4) best = s;
        if (best == null)   // (the other planet: one as large as that)
            for (Reefs.Site s : p.planet().atolls) if (best == null || Math.abs(s.shape().ring() - RING) < Math.abs(best.shape().ring() - RING)) best = s;
        return best;
    }

    static float[] ground(WorldPipeline p, int i1, int j1, int i2, int j2) throws Exception {
        return LocalTerrainProvider.withHydro(h -> p.get(i1, j1, i2, j2, false)[0]);
    }

    /** What the terrain model is told at every volcano, round every one of them, and at many places anywhere. */
    private static int[] told(PlanetMap map) {
        Random r = new Random(3);
        int all = 1, at = 1;
        for (double[] v : map.orogeny.sea.volcanoes) {
            int c = (int) Math.round(v[2] / 360 * PlanetMap.NC), q = (int) Math.round(PlanetMap.rowOf(v[1]));
            for (float[][] e : map.sample(c - 2, q - 2, c + 3, q + 3)) at = 31 * at + java.util.Arrays.deepHashCode(e);
        }
        for (int k = 0; k < 4000; k++) {
            int c = r.nextInt(PlanetMap.NC), q = r.nextInt(2 * PlanetMap.ZP) - PlanetMap.ZP;
            for (float[][] e : map.sample(c, q, c + 1, q + 1)) all = 31 * all + java.util.Arrays.deepHashCode(e);
        }
        return new int[]{all, at};
    }

    public static void main(String[] a) throws Exception {
        prepare(Path.of(a[0]));
        WorldPipeline p = open(false, 8);
        PlanetMap map = p.planet();
        is(map.atolls.isEmpty(), "a world without reefs has no atoll");
        int[] without = told(map);
        map.orogeny.sea.ringed = null;
        int[] plain = told(map);
        is(java.util.Arrays.equals(without, plain), "its terrain model is told what it was told before");
        // ---- the rule
        p = open(true, 8);
        map = p.planet();
        boolean real = Files.size(game.resolve("terrain-diffusion-models").resolve("pipeline_data.json")) > 10_000;
        is(map.atolls.size() == (real ? ATOLLS : ATOLLS_ROUND), "%d atolls (%d)", map.atolls.size(), real ? ATOLLS : ATOLLS_ROUND);
        Reefs.Site s = site(p);
        is(!real || Math.abs(s.shape().ring() - RING) < 2 && Math.abs(s.shape().sunk() - SUNK) < 1 && Math.abs(s.shape().floor() - FLOOR) < 2,
                "the one looked at: ring %.0f m, sunk %.1f m, floor %.1f m, column %.2f, row %.2f", s.shape().ring(), s.shape().sunk(), s.shape().floor(), (s.col() - 128) / 256, (s.row() - 128) / 256);
        int[] with = told(map);
        is(with[1] != without[1], "with reefs the terrain model is told something else at the volcanoes");
        // ---- the 30 m ground is the same from every window
        int si = (int) s.row(), sj = (int) s.col();
        Atoll atoll = Reefs.atoll(s);
        int half = (int) (atoll.radius() / 30) + 40;
        float[] big = ground(p, si - half, sj - half, si + half, sj + half);
        Random r = new Random(5);
        int off = 0;
        for (int k = 0; k < 24; k++) {
            int i = si - half + r.nextInt(2 * half - 60), j = sj - half + r.nextInt(2 * half - 60), h = 20 + r.nextInt(40), w = 20 + r.nextInt(40);
            float[] g = ground(p, i, j, i + h, j + w);
            for (int c = 0; c < h * w; c++) if (Math.abs(g[c] - big[(i + c / w - si + half) * 2 * half + j + c % w - sj + half]) > 0.005) off++;
        }
        // (the ground of the terrain models differs by up to a millimetre from window to window, in worlds without reefs too)
        is(off == 0, "the 30 m ground is the same from every window: %d pixels differ by more than 5 mm", off);
        // ---- the slope is laid wherever it stands higher than the bed, however little and however far out
        int left = 0, tried = 0;
        double far0 = 0;
        for (int k = 0; k < 40_000 && tried < 3000; k++) {
            double way = 2 * Math.PI * r.nextDouble(), d = atoll.radius() + 4000 * r.nextDouble();
            int i = (int) Math.floor(s.row() + d * Math.sin(way) / 30), j = (int) Math.floor(s.col() + d * Math.cos(way) / 30);
            Atoll.Place at = atoll.place((j + 0.5 - s.col()) * 30, (i + 0.5 - s.row()) * 30);
            if (at == null || at.in() > -500 || at.height() < -2500) continue;
            tried++;
            float[] bed = {(float) at.height() - 100};
            if (Math.abs(Reefs.apply(p, i, j, i + 1, j + 1, bed)[0] - at.height()) > 0.01) left++;
            else far0 = Math.max(far0, -at.in());
        }
        is(tried > 1000 && left == 0, "the outer slope is laid wherever it stands over the bed, tried out to %.0f m: left out at %d of %d pixels", far0, left, tried);
        double high = -1e9;
        int land = 0;
        for (float v : big) {
            high = Math.max(high, v);
            if (v > 0) land++;
        }
        is(high > 1 && high < 4 && land > 100, "nothing stands higher than its islets: %.1f m, %d pixels of land", high, land);
        // ---- away from every reef nothing changes
        int[][] far = {{si + 6000, sj}, {si, sj - 6000}, {si - 9000, sj + 4000}};
        float[][] there = new float[far.length][];
        for (int k = 0; k < far.length; k++) there[k] = ground(p, far[k][0], far[k][1], far[k][0] + 64, far[k][1] + 64);
        // ---- in blocks, at several scales
        for (int scale : new int[]{8, 30, 4, 2, 1}) {
            if (WorldScaleManager.clampScale(scale) != scale) {   // (1 block = 1 m is a world only where the game may be that tall)
                System.out.println("     scale " + scale + ": no such world here");
                continue;
            }
            p = open(true, scale);
            blocks(p, site(p), scale);
        }
        p = open(false, 8);
        int same = 0;
        for (int k = 0; k < far.length; k++) if (java.util.Arrays.equals(there[k], ground(p, far[k][0], far[k][1], far[k][0] + 64, far[k][1] + 64))) same++;
        is(same == far.length, "180 km and more from the atoll the ground is that of a world without reefs");
        System.out.println(bad == 0 ? "all right" : bad + " wrong");
        System.exit(bad == 0 ? 0 : 1);
    }

    /** Two tiles over one another on an islet, and what stands in them. */
    private static void blocks(WorldPipeline p, Reefs.Site s, int scale) throws Exception {
        Atoll a = Reefs.atoll(s);
        double[] islet = a.islets().get(0);
        for (double[] k : a.islets()) if (k[1] - k[0] > islet[1] - islet[0]) islet = k;
        double[][] ring = a.ring();
        int n = ring[0].length, m = (int) ((islet[0] + islet[1]) / 2 / a.length() * n) % n;
        // from the reef's edge to the islet; where a tile is too small for both, the islet's outer beach
        double px = ring[0][m], pz = ring[1][m], in = scale > 8 ? islet[3] + 60 : 0;
        for (double k = 0; k < in; k += 10) {
            px -= 10 * ring[0][m] / Math.hypot(ring[0][m], ring[1][m]);
            pz -= 10 * ring[1][m] / Math.hypot(ring[0][m], ring[1][m]);
            Atoll.Place at = a.place(px, pz);
            if (at.part() == Atoll.Part.ISLET && at.ashore() > 40) break;
        }
        int T = 256, bz = (int) Math.floor((s.row() + pz / 30) * scale) - T / 2, bx = (int) Math.floor((s.col() + px / 30) * scale) - T / 2;
        LocalTerrainProvider.HeightmapData d = LocalTerrainProvider.getInstance().fetchHeightmap(bz, bx, bz + T, bx + T);
        LocalTerrainProvider.HeightmapData e = LocalTerrainProvider.getInstance().fetchHeightmap(bz + 96, bx + 64, bz + 96 + T, bx + 64 + T);
        int differ = 0, zones = 0, low = 0, islets = 0, front = 0, wet = 0, alone = 0, dry = 0, biomes = 0, flat = 0, dense = 0, odd = 0;
        for (int r = 0; r < T; r++)
            for (int c = 0; c < T; c++) {
                int z = CoastStep.zone(d.shore[r * T + c]);
                if (z != 0) zones++;
                if (z == CoastStep.REEF_FRONT || z == CoastStep.REEF_GROOVE) front++;
                if (z == CoastStep.REEF_FLAT || z == CoastStep.REEF_LEE) {
                    int coral = CoastStep.reefCoral(d.shore[r * T + c]);
                    flat++;
                    if (coral >= 40) dense++;
                    if (coral < 1 || coral > 75) odd++;
                }
                int y = HeightConverter.convertToMinecraftHeight(d.heightmap[r][c]) - HeightConverter.seaLevel();
                if (z == CoastStep.ISLET) {
                    islets++;
                    if (CoastStep.distBlocks(d.shore[r * T + c]) * 30.0 / scale >= 23 && y < 1) low++;   // (the beach is widest at an islet's tips)
                    if (d.biomeIds[r][c] != TDBiome.SANDY_BEACH.id()) biomes++;
                } else if (z >= CoastStep.REEF_FRONT) {
                    if (d.heightmap[r][c] >= 0) dry++;
                    if (d.biomeIds[r][c] != TDBiome.CORAL_REEF.id() && d.biomeIds[r][c] != TDBiome.CORAL_LAGOON.id()) biomes++;
                }
                if (d.water != null && d.water[r][c] != LocalTerrainProvider.HeightmapData.NO_WATER) wet++;
                if (r >= 96 && c >= 64) {
                    int q = r - 96, o = c - 64;
                    if (d.heightmap[r][c] != e.heightmap[q][o] || d.shore[r * T + c] != e.shore[q * T + o] || d.biomeIds[r][c] != e.biomeIds[q][o]) differ++;
                }
            }
        is(differ == 0, "scale %d: two tiles agree on what they share: %d blocks differ", scale, differ);
        is(islets > 20 && low == 0, "scale %d: islets stand at least a block over the water: %d of %d do not", scale, low, islets);
        is(zones > islets && (scale != 4 && scale != 8 || front > 100), "scale %d: %d blocks of reef and islet, %d on the front", scale, zones, front);
        is(flat > 100 && odd == 0 && dense > 0.02 * flat && dense < 0.4 * flat, "scale %d: of %d blocks of the flat %d lie in its dense belt, %d say nothing of their coral", scale, flat, dense, odd);
        if (scale == 8) {
            WorldReefs.set(WorldReefs.NONE);
            is(LocalTerrainProvider.getInstance().fetchHeightmap(bz, bx, bz + T, bx + T) != d, "a kept tile is not taken for one of a world without reefs");
            WorldReefs.set(WorldReefs.ATOLLS);
        }
        is(dry == 0 && wet == 0 && biomes == 0, "scale %d: no reef over the water %d, no fresh water %d, no other biome %d", scale, dry, wet, biomes);
    }
}
