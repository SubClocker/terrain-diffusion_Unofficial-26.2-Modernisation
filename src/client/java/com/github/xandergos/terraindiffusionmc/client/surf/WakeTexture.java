package com.github.xandergos.terraindiffusionmc.client.surf;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import java.nio.ShortBuffer;

/**
 * The texture that holds the river ({@link RiverSurface}) and the wakes in it ({@link WakeField}), {@code uRiverWakeTex} of
 * the shader packs: one texture, as the packs' water programs have no texture unit to spare. Its layout is told in
 * {@code td_photon_wake.glsl}. Render thread.
 */
public final class WakeTexture {
    static final int WIDTH = 1024, HEIGHT = 1536;
    /** Blocks after which a place in the wakes' part comes round again. */
    public static final int SPAN = Wakes.SPAN;
    /** Squares sent to the graphics card in one frame at most (160 KB each). */
    private static final int A_FRAME = 6;

    /** Which square each place of the torus shows, as {tx, tz}; null before the first. */
    private static final int[][] HOLDS = new int[Wakes.TILES * Wakes.TILES][];
    /** The square each place shows, how far it has faded in (0..1), and whether it fades out as nothing stands there any more. */
    private static final WakeField.Tile[] TILE = new WakeField.Tile[HOLDS.length];
    private static final float[] SHOWN = new float[HOLDS.length];
    private static final boolean[] LEAVES = new boolean[HOLDS.length];
    /** A wake fades in and out in this time (ns), in steps of so much. */
    private static final double FADE = 0.5e9, STEP = 0.02e9;
    private static long stepped;
    private static boolean any;
    private static ShortBuffer buffer;
    /** The falls' part holds some. */
    private static boolean fallen;
    /** The sea bed's part holds one. */
    private static boolean bedded;

    private WakeTexture() {
    }

    /** The river's own part, the sea's, the falls' and the sea bed's; {@code fresh}: the texture is made anew, empty. */
    public static void river(int texture, float[] texels, float[] sea, float[] lips, short[] bed, int n, boolean fresh) {
        int[] was = begin(texture);
        try {
            if (fresh) {
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, WIDTH, HEIGHT, 0, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, (ShortBuffer) null);
                int rows = 64;
                ShortBuffer none = MemoryUtil.memCallocShort(WIDTH * rows * 4);
                for (int y = 0; y < HEIGHT; y += rows) GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, y, WIDTH, rows, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, none);
                MemoryUtil.memFree(none);
                lost();
                for (Wakes.Ready r : Wakes.picture()) if (r != null && r.tile != null) square(r);
            }
            int size = n * n * 4;
            ShortBuffer b = room(size);
            for (int i = 0; i < size; i++) b.put(Float.floatToFloat16(texels[i]));
            b.flip();
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 1024, n, n, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, b);
            if (sea != null) {
                b = room(size);
                for (int i = 0; i < size; i++) b.put(Float.floatToFloat16(sea[i]));
                b.flip();
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 512, 1280, n, n, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, b);
            }
            boolean falls = false;
            if (lips != null) for (int i = 3; i < size && !falls; i += 4) falls = lips[i] != 0;
            if (falls || fallen) {
                b = room(size);
                for (int i = 0; i < size; i++) b.put(falls ? Float.floatToFloat16(lips[i]) : 0);
                b.flip();
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 1280, n, n, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, b);
            }
            fallen = falls;
            if (bed != null || bedded) part(bed, n, 256, 1280);
            bedded = bed != null;
        } finally {
            end(was);
        }
    }

    /** The texture is gone: nothing of the wakes is in it any more. */
    public static void lost() {
        java.util.Arrays.fill(HOLDS, null);
        java.util.Arrays.fill(TILE, null);
        java.util.Arrays.fill(SHOWN, 0);
        java.util.Arrays.fill(LEAVES, false);
        any = fallen = bedded = false;
    }

    /** Sends the squares that have been drawn since. */
    public static void wakes(int texture) {
        int[] was = null;
        for (int i = 0; i < A_FRAME; i++) {
            Wakes.Ready r = Wakes.next();
            if (r == null) break;
            if (was == null) was = begin(texture);
            square(r);
        }
        // (asked for several times a frame)
        long now = System.nanoTime();
        if (now - stepped >= STEP) {
            float more = (float) (Math.min(now - stepped, 5 * STEP) / FADE);
            stepped = now;
            for (int k = 0; k < HOLDS.length; k++) {
                if (HOLDS[k] == null || !LEAVES[k] && SHOWN[k] >= 1) continue;
                if (was == null) was = begin(texture);
                SHOWN[k] = LEAVES[k] ? SHOWN[k] - more : Math.min(1, SHOWN[k] + more);
                if (LEAVES[k] && SHOWN[k] <= 0) fill(k, null);
                else own(k);
            }
        }
        if (was != null) end(was);
    }

    private static void square(Wakes.Ready r) {
        int k = (r.tz & Wakes.TILES - 1) * Wakes.TILES + (r.tx & Wakes.TILES - 1);
        int[] held = HOLDS[k];
        boolean same = held != null && held[0] == r.tx && held[1] == r.tz;
        if (r.tile == null) {
            if (same) LEAVES[k] = true;
            else if (held != null) fill(k, null);
            return;
        }
        // (one that is changed is not faded in again)
        if (!same) SHOWN[k] = 0;
        LEAVES[k] = false;
        HOLDS[k] = new int[]{r.tx, r.tz};
        fill(k, r.tile);
        any = true;
    }

    /** All of a place's texels; null: none, and nothing is held there any more. */
    private static void fill(int k, WakeField.Tile t) {
        int x = k % Wakes.TILES, z = k / Wakes.TILES, n = WakeField.N, c = WakeField.C;
        TILE[k] = t;
        part(t == null ? null : t.fine, n, x * n, z * n);
        part(t == null ? null : t.coarse, c, 256 + x * c, 1024 + z * c);
        part(t == null ? null : t.place, c, 512 + x * c, 1024 + z * c);
        if (t != null) {
            own(k);
            return;
        }
        part(null, c, 768 + x * c, 1024 + z * c);
        HOLDS[k] = null;
        SHOWN[k] = 0;
        LEAVES[k] = false;
    }

    /** The part that says how far the square has faded in. */
    private static void own(int k) {
        int c = WakeField.C;
        short[] from = TILE[k].own;
        float s = Math.max(0, Math.min(1, SHOWN[k]));
        short w = Float.floatToFloat16(s * s * (3 - 2 * s));
        ShortBuffer b = room(c * c * 4);
        for (int i = 0; i < c * c * 4; i += 4) b.put(from[i]).put(from[i + 1]).put(from[i + 2]).put(w);
        b.flip();
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 768 + k % Wakes.TILES * c, 1024 + k / Wakes.TILES * c, c, c, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, b);
    }

    private static void part(short[] texels, int n, int x, int y) {
        ShortBuffer b = room(n * n * 4);
        if (texels == null) for (int i = 0; i < n * n * 4; i++) b.put((short) 0);
        else b.put(texels);
        b.flip();
        GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, n, n, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, b);
    }

    /**
     * How far from (x, z) the picture is right: all of it, less where a place of the torus still holds a square that the
     * viewer has left behind (after a jump far off).
     */
    public static float reach(double x, double z) {
        if (!any) return 0;
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), tx = Wakes.first(bx), tz = Wakes.first(bz);
        double reach = Wakes.REACH;
        boolean some = false;
        for (int[] h : HOLDS) {
            if (h == null) continue;
            some = true;
            if (h[0] >= tx && h[0] < tx + Wakes.TILES && h[1] >= tz && h[1] < tz + Wakes.TILES) continue;
            // where that place lies now
            int ax = (tx + (h[0] - tx & Wakes.TILES - 1)) * WakeField.TILE, az = (tz + (h[1] - tz & Wakes.TILES - 1)) * WakeField.TILE;
            double dx = Math.max(0, Math.max(ax - x, x - ax - WakeField.TILE)), dz = Math.max(0, Math.max(az - z, z - az - WakeField.TILE));
            reach = Math.min(reach, Math.hypot(dx, dz));
        }
        any = some;
        return some && reach > 4 ? (float) reach : 0;
    }

    private static ShortBuffer room(int n) {
        if (buffer == null || buffer.capacity() < n) {
            if (buffer != null) MemoryUtil.memFree(buffer);
            buffer = MemoryUtil.memAllocShort(n);
        }
        return buffer.clear();
    }

    private static int[] begin(int texture) {
        int[] was = {GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING)};
        if (was[1] != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        return was;
    }

    private static void end(int[] was) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, was[0]);
        if (was[1] != 0) GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, was[1]);
    }
}
