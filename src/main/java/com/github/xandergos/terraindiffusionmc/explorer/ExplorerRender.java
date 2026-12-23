package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCaches;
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
     * Most samples one output pixel averages over its footprint. Within a few degrees of a pole a pixel of a globe or
     * polar picture covers a whole arc of the flat world's rows (thousands of data samples east-west); it then gets this
     * many, spread evenly over its footprint.
     */
    static final int MAX_SAMPLES = 16;
    /** Samples gathered at once (bounds a band's memory however many samples its pixels take). */
    private static final int CHUNK = 1 << 15;
    /**
     * Whether pixels average over their footprint on the ground (on) or are read at their centre only (off: the
     * renderer before footprints, kept for comparisons).
     */
    static volatile boolean footprints = true;

    /**
     * Paints rows [y0, y1) of a w-wide output: {@code out[k]} receives layer k's ARGB pixels for those rows (row-major,
     * (y1 - y0) * w). The raster's pixel size (m) is {@code pixelM}.
     *
     * <p>Each pixel stands for its footprint on the world, found from where its neighbours are ({@link Positions} of
     * x + 1 and y + 1): a parallelogram in native pixels. Where that footprint is wider than the data's spacing the pixel
     * is the average of samples spread over it ({@link #MAX_SAMPLES} at most), so a picture is not aliased where it
     * shrinks the flat world: towards the poles a globe, polar or Robinson pixel covers 1 / cos(latitude) times more
     * native pixels east-west than north-south, and near a pole a whole ring of them. Where the footprint is no wider
     * than the data (map tiles, the planet textures, most of an export) a pixel is read at its centre, as before.
     */
    static void paintRows(int w, int y0, int y1, Positions pos, ExplorerRaster.Sources src, float pixelM, List<String> layers,
                          List<ExplorerPaint.Options> opts, int[][] out, BooleanSupplier cancelled) {
        int rows = y1 - y0, bands = (rows + BAND - 1) / BAND;
        double doy = src.doy;
        boolean fp = footprints;
        for (int k = 0; k < layers.size(); k++)
            if (layers.get(k).startsWith("satellite")) {
                if (opts.get(k).satRealSun) src.castReal = true;
                else src.castNw = true;
            }
        double d = src.spacing(), per = src.isPlanet ? WorldPlanet.periodNative() : 0;
        ExplorerPool.parallelRows(bands, b -> {
            if (cancelled.getAsBoolean()) return;
            int ya = y0 + b * BAND, yb = Math.min(y1, ya + BAND), n = (yb - ya) * w;
            // positions of the band's pixels and (footprints) of one more column and row
            int gw = fp ? w + 1 : w, gh = fp ? yb - ya + 1 : yb - ya;
            double[] gi = new double[gw * gh], gj = new double[gw * gh];
            boolean[] gv = new boolean[gw * gh];
            double[] ij = new double[2];
            for (int y = 0; y < gh; y++)
                for (int x = 0; x < gw; x++) {
                    int g = y * gw + x;
                    if (pos.at(x, ya + y, ij)) {
                        gi[g] = ij[0];
                        gj[g] = ij[1];
                        gv[g] = true;
                    }
                }
            int off = (ya - y0) * w;
            // samples of each pixel: start in the sample list, count
            int[] count = new int[n];
            double[] fa = fp ? new double[4 * n] : null;   // footprint axes (ai, aj, bi, bj) per pixel
            for (int y = ya; y < yb; y++)
                for (int x = 0; x < w; x++) {
                    int p = (y - ya) * w + x, g = (y - ya) * gw + x;
                    if (!gv[g]) continue;
                    count[p] = 1;
                    if (!fp) continue;
                    // footprint axes: forward differences, backward at the picture's (or the map's) edge
                    double ai, aj, bi, bj;
                    if (gv[g + 1]) { ai = gi[g + 1] - gi[g]; aj = gj[g + 1] - gj[g]; }
                    else if (x > 0 && gv[g - 1]) { ai = gi[g] - gi[g - 1]; aj = gj[g] - gj[g - 1]; }
                    else continue;
                    if (gv[g + gw]) { bi = gi[g + gw] - gi[g]; bj = gj[g + gw] - gj[g]; }
                    else if (y > ya && gv[g - gw]) { bi = gi[g] - gi[g - gw]; bj = gj[g] - gj[g - gw]; }
                    else continue;
                    if (per > 0) {   // east-west the shorter way round the planet
                        aj -= per * Math.rint(aj / per);
                        bj -= per * Math.rint(bj / per);
                    }
                    int na = (int) Math.ceil(Math.hypot(ai, aj) / d - 0.3), nb = (int) Math.ceil(Math.hypot(bi, bj) / d - 0.3);
                    na = Math.max(1, na);
                    nb = Math.max(1, nb);
                    while ((long) na * nb > MAX_SAMPLES) {
                        if (na >= nb) na = Math.max(1, MAX_SAMPLES / nb);
                        else nb = Math.max(1, MAX_SAMPLES / na);
                    }
                    count[p] = na * nb;
                    fa[4 * p] = ai; fa[4 * p + 1] = aj; fa[4 * p + 2] = bi; fa[4 * p + 3] = bj;
                    if (na * nb > 1) count[p] = (na << 16) | nb;   // packed: more than one sample
                }
            int p0 = 0;
            while (p0 < n) {
                if (cancelled.getAsBoolean()) return;
                // a chunk of pixels whose samples fit CHUNK
                int p1 = p0, m = 0;
                while (p1 < n) {
                    int c = samples(count[p1]);
                    if (m > 0 && m + c > CHUNK) break;
                    m += c;
                    p1++;
                }
                ExplorerRaster.Raster r = new ExplorerRaster.Raster(Math.max(1, m));
                r.pixelM = pixelM;
                int s = 0;
                for (int p = p0; p < p1; p++) {
                    int c = count[p];
                    if (c == 0) continue;
                    int g = (p / w) * gw + p % w;
                    if (c == 1) {
                        r.ni[s] = gi[g];
                        r.nj[s] = gj[g];
                        r.valid[s++] = true;
                        continue;
                    }
                    int na = c >>> 16, nb = c & 0xffff;
                    double ai = fa[4 * p], aj = fa[4 * p + 1], bi = fa[4 * p + 2], bj = fa[4 * p + 3];
                    for (int v = 0; v < nb; v++)
                        for (int u = 0; u < na; u++) {
                            double fu = (u + 0.5) / na - 0.5, fv = (v + 0.5) / nb - 0.5;
                            r.ni[s] = gi[g] + fu * ai + fv * bi;
                            r.nj[s] = gj[g] + fu * aj + fv * bj;
                            r.valid[s++] = true;
                        }
                }
                ExplorerRaster.gather(r, src);
                for (int k = 0; k < layers.size(); k++) {
                    String id = layers.get(k);
                    int[] dst = out[k];
                    int q = 0;
                    if (id.equals(SEA_MASK)) {   // 1 where most of the pixel is sea or lake (as the page's seamask), else 0
                        for (int p = p0; p < p1; p++) {
                            int c = samples(count[p]), wet = 0;
                            for (int e = q + c; q < e; q++)
                                if (r.valid[q] && r.elev != null && (r.elev[q] < 0 || (r.water != null && r.water[q] == 2))) wet++;
                            dst[off + p] = 2 * wet > c ? 1 : 0;
                        }
                        continue;
                    }
                    if (id.equals("satellite_clear")) id = "satellite";   // its options carry no clouds
                    ExplorerPaint.Options o = opts.get(k);
                    for (int p = p0; p < p1; p++) {
                        int c = samples(count[p]);
                        if (c == 0) { dst[off + p] = 0; continue; }
                        if (c == 1) { dst[off + p] = ExplorerPaint.colour(id, r, q++, o, doy); continue; }
                        dst[off + p] = average(id, r, q, c, o, doy);
                        q += c;
                    }
                }
                p0 = p1;
            }
        });
    }

    /** Samples of a pixel from its packed count (0 off the map, 1, or na << 16 | nb). */
    private static int samples(int c) {
        return c <= 1 ? c : (c >>> 16) * (c & 0xffff);
    }

    /** The mean colour of samples [q, q + c) (alpha-weighted, so a transparent sample does not darken the rest). */
    private static int average(String id, ExplorerRaster.Raster r, int q, int c, ExplorerPaint.Options o, double doy) {
        long sa = 0, sr = 0, sg = 0, sb = 0;
        for (int k = 0; k < c; k++) {
            int v = ExplorerPaint.colour(id, r, q + k, o, doy);
            int a = v >>> 24;
            if (a == 0) continue;
            sa += a;
            sr += (long) ((v >> 16) & 255) * a;
            sg += (long) ((v >> 8) & 255) * a;
            sb += (long) (v & 255) * a;
        }
        if (sa == 0) return 0;
        int a = (int) ((sa + c / 2) / c);
        return (a << 24) | (int) ((sr + sa / 2) / sa) << 16 | (int) ((sg + sa / 2) / sa) << 8 | (int) ((sb + sa / 2) / sa);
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
        int opened = WorldCaches.number();
        ExplorerRaster.WeatherGrid g = ExplorerRaster.WeatherGrid.planet(f, 720, 360, cancelled);
        if (opened == WorldCaches.number()) planetWeather = new Object[]{key, g};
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
        src.groundMetric = true;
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
