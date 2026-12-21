package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.weather.GlobalWeatherField;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/**
 * Server-side rendering of the explorer's layers ({@link ExplorerLayers}, {@link ExplorerPaint}) for any arrangement
 * of output pixels: map tiles, the world views' planet textures and the exports. A caller says where each output
 * pixel is ({@link Positions}); rows are gathered and painted in bands on {@link ExplorerPool}.
 */
final class ExplorerRender {
    private ExplorerRender() {}

    /** Where output pixel (x, y) is: native (i, j) into out[0], out[1]; false off the map. */
    interface Positions {
        boolean at(int x, int y, double[] out);
    }

    /** Rows per band painted on one pool thread. */
    private static final int BAND = 8;

    /** A pseudo layer for {@link #paintRows}: 1 on sea and lakes, 0 elsewhere (exports cut frontier tints with it). */
    static final String SEA_MASK = "_seamask";

    /**
     * Paints rows [y0, y1) of a w-wide output: {@code out[k]} receives layer k's ARGB pixels for those rows (row-major,
     * (y1 - y0) * w). The raster's pixel size (m) is {@code pixelM}.
     */
    static void paintRows(int w, int y0, int y1, Positions pos, ExplorerRaster.Sources src, float pixelM, List<String> layers,
                          List<ExplorerPaint.Options> opts, int[][] out, BooleanSupplier cancelled) {
        int rows = y1 - y0, bands = (rows + BAND - 1) / BAND;
        double doy = src.doy;
        ExplorerPool.parallelRows(bands, b -> {
            if (cancelled.getAsBoolean()) return;
            int ya = y0 + b * BAND, yb = Math.min(y1, ya + BAND), n = (yb - ya) * w;
            ExplorerRaster.Raster r = new ExplorerRaster.Raster(n);
            r.pixelM = pixelM;
            double[] ij = new double[2];
            for (int y = ya; y < yb; y++)
                for (int x = 0; x < w; x++) {
                    int p = (y - ya) * w + x;
                    if (pos.at(x, y, ij)) {
                        r.ni[p] = ij[0];
                        r.nj[p] = ij[1];
                        r.valid[p] = true;
                    }
                }
            ExplorerRaster.gather(r, src);
            int off = (ya - y0) * w;
            for (int k = 0; k < layers.size(); k++) {
                String id = layers.get(k);
                int[] dst = out[k];
                if (id.equals(SEA_MASK)) {   // 1 where sea or lake (as the page's seamask), else 0
                    for (int p = 0; p < n; p++)
                        dst[off + p] = r.valid[p] && r.elev != null && (r.elev[p] < 0 || (r.water != null && r.water[p] == 2)) ? 1 : 0;
                    continue;
                }
                if (id.equals("satellite_clear")) id = "satellite";   // its options carry no clouds
                ExplorerPaint.Options o = opts.get(k);
                for (int p = 0; p < n; p++) dst[off + p] = ExplorerPaint.colour(id, r, p, o, doy);
            }
        });
    }

    /** The data a set of layers needs. */
    static int needs(List<String> layers) {
        int needs = 0;
        for (String id : layers) {
            ExplorerLayers.Layer l = ExplorerLayers.get(id.equals("satellite_clear") ? "satellite" : id);
            if (l != null) needs |= l.needs();
        }
        if ((needs & (ExplorerRaster.WEATHER)) != 0) needs |= ExplorerRaster.SUN;
        return needs;
    }

    /** The weather field the maps read now (or at a clock when no world is open). */
    static GlobalWeatherField field(Long clock) {
        return ExplorerWeather.field(clock, ExplorerWeather.climate(ExplorerPlanet.active()));
    }

    // =========================================================================
    // Planet: equirectangular weather grid, cached for a clock
    // =========================================================================

    private static volatile Object[] planetWeather;   // {key, grid}

    /** The whole planet's weather on a 720 x 360 grid (half a degree), cached for one clock. */
    static ExplorerRaster.WeatherGrid planetWeather(Long clock, BooleanSupplier cancelled) {
        GlobalWeatherField f = field(clock);
        String key = ExplorerTiles.worldKey() + ":" + f.clock() + ":" + f.source();
        Object[] c = planetWeather;
        if (c != null && key.equals(c[0])) return (ExplorerRaster.WeatherGrid) c[1];
        ExplorerRaster.WeatherGrid g = ExplorerRaster.WeatherGrid.planet(f, 720, 360, cancelled);
        planetWeather = new Object[]{key, g};
        return g;
    }

    // =========================================================================
    // Map tiles and planet textures
    // =========================================================================

    /**
     * The layers of one map tile, 256 px a side: {@code kind} "c" for a climate tile's footprint (64 native px a pixel),
     * "n" for a detail tile at level L.
     */
    static byte[][] tile(List<String> layers, String kind, int level, int ti, int tj, List<ExplorerPaint.Options> opts,
                         Long clock) throws IOException {
        int size = 256;
        double span = "c".equals(kind) ? (double) ExplorerTiles.C * ExplorerRaster.CELL : (double) (ExplorerTiles.T << level);
        double step = span / size, i0 = ti * span, j0 = tj * span;
        int needs = needs(layers);
        ExplorerRaster.Detail detail = "c".equals(kind) ? ExplorerRaster.Detail.CLIMATE : ExplorerRaster.Detail.NATIVE;
        ExplorerRaster.WeatherGrid wg = null;
        GlobalWeatherField f = null;
        if ((needs & ExplorerRaster.WEATHER) != 0) {
            f = field(clock);
            // a weather node every 4 output pixels (at least a native pixel), shared edges: seamless between tiles
            wg = ExplorerRaster.WeatherGrid.box(f, i0, j0, i0 + span, j0 + span, Math.max(1, step * 4), 65, () -> false);
        }
        long clk = f != null ? f.clock() : ExplorerWeather.time(clock)[0];
        ExplorerRaster.Sources src = new ExplorerRaster.Sources(detail, level, needs, wg, clk);
        int[][] out = new int[layers.size()][size * size];
        paintRows(size, 0, size, (x, y, o) -> {
            o[0] = i0 + (y + 0.5) * step;
            o[1] = j0 + (x + 0.5) * step;
            return true;
        }, src, (float) (step * ExplorerRaster.M_PER_NATIVE), layers, opts, out, () -> false);
        byte[][] png = new byte[layers.size()][];
        for (int k = 0; k < layers.size(); k++) png[k] = png(out[k], size, size);
        return png;
    }

    /** The layers over the whole planet, equirectangular, w x w/2 (planet worlds). */
    static byte[][] planet(List<String> layers, int w, List<ExplorerPaint.Options> opts, Long clock) throws IOException {
        int h = w / 2;
        int needs = needs(layers);
        ExplorerRaster.WeatherGrid wg = (needs & ExplorerRaster.WEATHER) != 0 ? planetWeather(clock, () -> false) : null;
        long clk = wg != null ? wg.clock : ExplorerWeather.time(clock)[0];
        ExplorerRaster.Sources src = new ExplorerRaster.Sources(ExplorerRaster.Detail.PLANET, 0, needs, wg, clk);
        int[][] out = new int[layers.size()][w * h];
        float pixelM = (float) (WorldPlanet.periodMetres() / w);
        paintRows(w, 0, h, (x, y, o) -> {
            double lat = 90.0 - (y + 0.5) * 180.0 / h, lon = -180.0 + (x + 0.5) * 360.0 / w;
            double[] ij = ExplorerRaster.nativeOfGeo(lat, lon);
            o[0] = ij[0];
            o[1] = ij[1];
            return true;
        }, src, pixelM, layers, opts, out, () -> false);
        byte[][] png = new byte[layers.size()][];
        for (int k = 0; k < layers.size(); k++) png[k] = png(out[k], w, h);
        return png;
    }

    /** Layer PNGs as one answer: for each, a 4-byte big-endian length and the PNG. */
    static byte[] pack(byte[][] pngs) {
        int n = 0;
        for (byte[] b : pngs) n += 4 + b.length;
        byte[] out = new byte[n];
        int o = 0;
        for (byte[] b : pngs) {
            out[o] = (byte) (b.length >>> 24);
            out[o + 1] = (byte) (b.length >>> 16);
            out[o + 2] = (byte) (b.length >>> 8);
            out[o + 3] = (byte) b.length;
            System.arraycopy(b, 0, out, o + 4, b.length);
            o += 4 + b.length;
        }
        return out;
    }

    static byte[] png(int[] argb, int w, int h) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(1024, argb.length / 2));
        PngWriter pw = new PngWriter(bos, w, h, Deflater.BEST_SPEED);
        pw.rows(argb, 0, h);
        pw.finish();
        return bos.toByteArray();
    }

    // =========================================================================
    // Streaming PNG writer
    // =========================================================================

    /** A PNG (RGBA, 8 bits) written row by row, so an export never holds more than a strip of itself. */
    static final class PngWriter {
        private final OutputStream out;
        private final int w, h;
        private final DeflaterOutputStream z;
        private final Deflater deflater;
        private final ChunkStream chunks;
        private byte[] prev, cur;
        private int written;

        PngWriter(OutputStream out, int w, int h, int level) throws IOException {
            this.out = out;
            this.w = w;
            this.h = h;
            out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'});
            byte[] ihdr = new byte[13];
            put32(ihdr, 0, w);
            put32(ihdr, 4, h);
            ihdr[8] = 8;    // bit depth
            ihdr[9] = 6;    // RGBA
            chunk(out, "IHDR", ihdr, 13);
            chunks = new ChunkStream(out);
            deflater = new Deflater(level);
            z = new DeflaterOutputStream(chunks, deflater, 1 << 16);
            prev = new byte[w * 4];
            cur = new byte[w * 4];
        }

        /** Writes rows from argb (row-major, w wide) starting at row r0 of that array, n rows. */
        void rows(int[] argb, int r0, int n) throws IOException {
            byte[] line = new byte[1 + w * 4];
            for (int r = 0; r < n; r++) {
                int o = (r0 + r) * w;
                for (int x = 0; x < w; x++) {
                    int c = argb[o + x], q = x * 4;
                    cur[q] = (byte) (c >> 16);
                    cur[q + 1] = (byte) (c >> 8);
                    cur[q + 2] = (byte) c;
                    cur[q + 3] = (byte) (c >>> 24);
                }
                // filter "Up" for the first row is plain; the Paeth filter costs more than it saves here
                line[0] = 2;   // Up
                for (int k = 0; k < cur.length; k++) line[1 + k] = (byte) (cur[k] - prev[k]);
                z.write(line);
                byte[] t = prev;
                prev = cur;
                cur = t;
                written++;
            }
        }

        void finish() throws IOException {
            if (written != h) throw new IOException("PNG: " + written + " rows of " + h);
            z.finish();
            deflater.end();
            chunks.flushChunk();
            chunk(out, "IEND", new byte[0], 0);
            out.flush();
        }

        private static void put32(byte[] b, int o, int v) {
            b[o] = (byte) (v >>> 24);
            b[o + 1] = (byte) (v >>> 16);
            b[o + 2] = (byte) (v >>> 8);
            b[o + 3] = (byte) v;
        }

        static void chunk(OutputStream out, String type, byte[] data, int len) throws IOException {
            byte[] hdr = new byte[8];
            put32(hdr, 0, len);
            byte[] t = type.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            System.arraycopy(t, 0, hdr, 4, 4);
            out.write(hdr);
            out.write(data, 0, len);
            CRC32 crc = new CRC32();
            crc.update(t);
            crc.update(data, 0, len);
            byte[] c = new byte[4];
            put32(c, 0, (int) crc.getValue());
            out.write(c);
        }

        /** Collects deflated bytes into IDAT chunks of up to 256 KB. */
        private static final class ChunkStream extends OutputStream {
            private final OutputStream out;
            private final byte[] buf = new byte[1 << 18];
            private int n;

            ChunkStream(OutputStream out) {
                this.out = out;
            }

            @Override
            public void write(int b) throws IOException {
                if (n == buf.length) flushChunk();
                buf[n++] = (byte) b;
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                while (len > 0) {
                    if (n == buf.length) flushChunk();
                    int k = Math.min(len, buf.length - n);
                    System.arraycopy(b, off, buf, n, k);
                    n += k;
                    off += k;
                    len -= k;
                }
            }

            void flushChunk() throws IOException {
                if (n == 0) return;
                chunk(out, "IDAT", buf, n);
                n = 0;
            }
        }
    }
}
