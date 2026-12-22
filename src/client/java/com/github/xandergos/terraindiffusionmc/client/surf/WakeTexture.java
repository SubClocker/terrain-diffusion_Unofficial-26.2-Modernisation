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
    private static boolean any;
    private static ShortBuffer buffer;

    private WakeTexture() {
    }

    /** The river's own part; {@code fresh}: the texture is made anew, empty. */
    public static void river(int texture, float[] texels, int n, boolean fresh) {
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
        } finally {
            end(was);
        }
    }

    /** The texture is gone: nothing of the wakes is in it any more. */
    public static void lost() {
        java.util.Arrays.fill(HOLDS, null);
        any = false;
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
        if (was != null) end(was);
    }

    private static void square(Wakes.Ready r) {
        int x = r.tx & Wakes.TILES - 1, z = r.tz & Wakes.TILES - 1, n = WakeField.N, c = WakeField.C;
        WakeField.Tile t = r.tile;
        int[] held = HOLDS[z * Wakes.TILES + x];
        if (t == null && held == null) return;
        part(t == null ? null : t.fine, n, x * n, z * n);
        part(t == null ? null : t.coarse, c, 256 + x * c, 1024 + z * c);
        part(t == null ? null : t.place, c, 512 + x * c, 1024 + z * c);
        part(t == null ? null : t.own, c, 768 + x * c, 1024 + z * c);
        HOLDS[z * Wakes.TILES + x] = t == null ? null : new int[]{r.tx, r.tz};
        any |= t != null;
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
