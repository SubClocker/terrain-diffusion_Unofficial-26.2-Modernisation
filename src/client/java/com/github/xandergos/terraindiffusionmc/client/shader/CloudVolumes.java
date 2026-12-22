package com.github.xandergos.terraindiffusionmc.client.shader;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.InflaterInputStream;

/**
 * The simulated clouds the shaders draw, read from the mod's resources (made by {@code tools/clouds/make.py}):
 *
 * <ul>
 *   <li><b>Heaps</b>: single cumulus clouds, congestus and cumulonimbus grown in a small large-eddy model, 4 x 4 tiles of
 *   one 3D texture: R the distance inside the surface, G the sky seen, B how far the cloud has mixed with the dry air,
 *   A the cloud overhead.</li>
 *   <li><b>Cells</b>: two tiling pictures side by side, each with a rim of 8 texels that goes on with its other side.
 *   Layers of cells grown the same way: R tufts (floccus), G close cells (perlucidus), B large closed cells
 *   (stratocumulus), A rolls (undulatus), each evened out so that the share of it above 1 - c is c. And cirrus, the trails of
 *   falling ice: R fibratus, G uncinus, B spissatus, A fine threads.</li>
 * </ul>
 *
 * <p>Each file is a header ({@code TDCV}, width, height, depth as ints) and a zlib stream of the four channels one after the
 * other, every byte stored less its prediction from its neighbours in x, y and z (three differences in turn). Pure Java: no
 * game or GL classes.
 */
public final class CloudVolumes {
    /** A decoded texture: RGBA bytes, x fastest, then y, then z. */
    public record Volume(int width, int height, int depth, byte[] rgba) {
    }

    private static final int MAGIC = 0x54444356;

    private CloudVolumes() {
    }

    public static Volume heaps() throws IOException {
        return read("/td_clouds/heaps.tdcv");
    }

    public static Volume cells() throws IOException {
        return read("/td_clouds/cells.tdcv");
    }

    private static Volume read(String resource) throws IOException {
        try (InputStream in = CloudVolumes.class.getResourceAsStream(resource)) {
            if (in == null) throw new IOException("missing " + resource);
            return decode(in);
        }
    }

    static Volume decode(InputStream in) throws IOException {
        DataInputStream d = new DataInputStream(new BufferedInputStream(in, 1 << 16));
        if (d.readInt() != MAGIC) throw new IOException("not a cloud volume");
        int w = d.readInt(), h = d.readInt(), n = d.readInt();
        if (w <= 0 || h <= 0 || n <= 0 || (long) w * h * n > 64_000_000L) throw new IOException("bad size " + w + "x" + h + "x" + n);
        byte[] out = new byte[w * h * n * 4];
        byte[] plane = new byte[w * h * n];
        try (InputStream z = new InflaterInputStream(d)) {
            for (int c = 0; c < 4; c++) {
                if (z.readNBytes(plane, 0, plane.length) != plane.length) throw new IOException("cut short");
                // undo the differences, last taken first: along z, y, x
                int layer = w * h;
                for (int k = layer; k < plane.length; k++) plane[k] += plane[k - layer];
                for (int s = 0; s < n; s++) {
                    for (int k = s * layer + w; k < (s + 1) * layer; k++) plane[k] += plane[k - w];
                }
                for (int r = 0; r < plane.length; r += w) {
                    for (int k = r + 1; k < r + w; k++) plane[k] += plane[k - 1];
                }
                for (int k = 0; k < plane.length; k++) out[4 * k + c] = plane[k];
            }
        }
        return new Volume(w, h, n, out);
    }
}
