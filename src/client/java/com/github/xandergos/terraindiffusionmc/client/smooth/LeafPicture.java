package com.github.xandergos.terraindiffusionmc.client.smooth;

/**
 * The picture on a face of leaves whose corners have moved. It stays upright and as large as it was, seen straight at the block's
 * side: where a corner moves along the face, the picture is cut there and not pulled. A face that grows shows
 * another part of its picture, and the picture is stretched only if there is no more of it. For one face at a time.
 */
final class LeafPicture {
    /** Where the four corners are in the picture. */
    final float[] u = new float[4], v = new float[4];
    /** Along the face, by its two axes: where the corners were, and how far they moved. */
    private final float[] a = new float[4], b = new float[4], da = new float[4], db = new float[4];

    /**
     * Sets a corner of the face: where it was, where it is now, and its place in the picture.
     *
     * @param side the side of the block that the face is of: down, up, north, south, west, east
     */
    void corner(int i, int side, float x, float y, float z, float toX, float toY, float toZ, float u, float v) {
        a[i] = side < 4 ? x : z;
        b[i] = side < 2 ? z : y;
        da[i] = (side < 4 ? toX : toZ) - a[i];
        db[i] = (side < 2 ? toZ : toY) - b[i];
        this.u[i] = u;
        this.v[i] = v;
    }

    /** Lays the picture anew. Returns false, and changes nothing, if the face has no width. */
    boolean lay() {
        float a1 = a[1] - a[0], b1 = b[1] - b[0], a3 = a[3] - a[0], b3 = b[3] - b[0], area = a1 * b3 - b1 * a3;
        if (Math.abs(area) < 1e-4f) {
            return false;
        }
        along(u, a1, b1, a3, b3, area);
        along(v, a1, b1, a3, b3, area);
        return true;
    }

    /** One coordinate of the picture, moved with the corners and kept within what the face had. */
    private void along(float[] t, float a1, float b1, float a3, float b3, float area) {
        float t1 = t[1] - t[0], t3 = t[3] - t[0], perA = (t1 * b3 - t3 * b1) / area, perB = (t3 * a1 - t1 * a3) / area;
        float from = Math.min(Math.min(t[0], t[1]), Math.min(t[2], t[3])), to = Math.max(Math.max(t[0], t[1]), Math.max(t[2], t[3]));
        float low = Float.MAX_VALUE, high = -Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            t[i] += perA * da[i] + perB * db[i];
            low = Math.min(low, t[i]);
            high = Math.max(high, t[i]);
        }
        float scale = high - low > to - from ? (to - from) / (high - low) : 1;
        float start = scale < 1 ? from : Math.max(from, Math.min(low, to - (high - low)));
        for (int i = 0; i < 4; i++) {
            t[i] = Math.max(from, Math.min(start + (t[i] - low) * scale, to));
        }
    }
}
