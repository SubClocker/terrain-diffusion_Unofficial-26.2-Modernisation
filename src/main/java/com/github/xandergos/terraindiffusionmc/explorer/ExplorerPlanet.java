package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PlanetMap;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * The whole planet of a planet world as one longitude/latitude grid, for the explorer's globe and world maps. It is
 * read from the planet's own large-scale map ({@link PlanetMap#trueClimate}): the land, elevation and climate the
 * terrain model is steered by, not the generated terrain itself (that would mean running the model over the whole
 * planet). Read once per world (some seconds, in parallel), cached, and read-only: nothing here changes generation.
 */
final class ExplorerPlanet {

    /** Grid size: 3 coarse cells per grid pixel each way (the planet is 5184 x 2592 coarse cells). */
    static final int GW = WorldPlanet.PERIOD_CELLS / 3, GH = GW / 2;
    static final String[] CHANNELS = {"elev", "temp", "bio4", "precip", "bio15"};

    private static volatile String cachedKey;
    private static volatile byte[] cached;

    private ExplorerPlanet() {}

    static boolean active() {
        return LocalTerrainProvider.isPlanet() && LocalTerrainProvider.planetMap() != null;
    }

    static Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean on = active();
        m.put("planet", on);
        if (on) {
            m.put("period_blocks", WorldPlanet.periodBlocks());
            m.put("pole_blocks", WorldPlanet.poleBlocks());
            m.put("grid_w", GW);
            m.put("grid_h", GH);
            m.put("grid_channels", CHANNELS);
            m.put("preset", LocalTerrainProvider.getContinentSize().id);
            m.put("metres_round", WorldPlanet.periodMetres());
        }
        return m;
    }

    /** The grid of {@link #grid} unpacked: one short array per channel of {@link #CHANNELS}; null when not a planet. */
    static short[][] channels() throws java.io.IOException {
        byte[] gz = grid();
        if (gz == null) return null;
        byte[] raw;
        try (java.util.zip.GZIPInputStream in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(gz), 1 << 16)) {
            raw = in.readAllBytes();
        }
        int n = GW * GH;
        short[][] out = new short[CHANNELS.length][n];
        java.nio.ShortBuffer sb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        for (short[] a : out) sb.get(a);
        return out;
    }

    /**
     * Int16 little-endian, channel-major, each GW*GH row-major: row 0 at the north pole, column 0 at longitude -180
     * (pixel centres at lat 90-(r+.5)*180/GH, lon -180+(c+.5)*360/GW). Units: elevation m, temperature degC x100,
     * BIO4 (temperature SD x100) as is, rainfall mm, BIO15 % x100. Gzipped. Null when the world is not a planet.
     */
    static synchronized byte[] grid() {
        PlanetMap pm = LocalTerrainProvider.planetMap();
        if (pm == null || !LocalTerrainProvider.isPlanet()) return null;
        String key = ExplorerTiles.worldKey() + ":p" + WorldPlanet.version();
        if (key.equals(cachedKey) && cached != null) return cached;
        int opened = WorldCaches.number();
        int n = GW * GH;
        short[][] out = new short[CHANNELS.length][n];
        float[] mul = {1f, 100f, 1f, 1f, 100f};
        IntStream.range(0, GH).parallel().forEach(r -> {
            double lat = 90.0 - (r + 0.5) * 180.0 / GH;
            int row = (int) Math.floor(WorldPlanet.rowOfLatitude(lat));
            for (int c = 0; c < GW; c++) {
                int col = c * 3 + 1 - WorldPlanet.PERIOD_CELLS / 2;   // lon -180 at col -NC/2
                float[][] v = pm.trueClimate(row, col, row + 1, col + 1);
                int o = r * GW + c;
                for (int k = 0; k < CHANNELS.length; k++) {
                    float f = v[k][0] * mul[k];
                    out[k][o] = (short) Math.max(-32767, Math.min(32767, Math.round(Float.isFinite(f) ? f : 0f)));
                }
            }
        });
        ByteBuffer buf = ByteBuffer.allocate(CHANNELS.length * n * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (short[] a : out) for (short f : a) buf.putShort(f);
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(n * 3);
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bos, 1 << 16)) {
            gz.write(buf.array());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        byte[] made = bos.toByteArray();
        if (opened == WorldCaches.number()) {
            cached = made;
            cachedKey = key;
        }
        return made;
    }
}
