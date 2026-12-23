package com.github.xandergos.terraindiffusionmc.client.foliage;

/**
 * What Fabric's renderer interface has no word for, passed to Sodium's section builder beside the
 * quad it belongs to (see the mixins in {@code mixin.sodium}): the ambient occlusion of each corner,
 * which Sodium and Iris keep apart from the colour, and, by the quad's tag, that a blade of grass is a
 * small plant to shader packs although it belongs to a ground block.
 */
public final class DetailVertexData {
    /** Tags of the added quads. */
    public static final int PLANT = 0x7D6A55, TUFT = 0x7D1EAF;
    /** Tags of the smooth ground, and of the water drawn under it at a shore. */
    public static final int GROUND = 0x7D6B0D, WATER = 0x7D3A7E;

    private static final ThreadLocal<DetailVertexData> OF_THREAD = ThreadLocal.withInitial(DetailVertexData::new);
    private static volatile boolean available;

    /** Shade of the four corners of the quad being handed over, 0..1. */
    public final float[] shade = new float[4];
    /** Light of the four corners, for the smooth ground only; -1 for a quad that glows. */
    public final int[] light = new int[4];

    private DetailVertexData() {
    }

    public static DetailVertexData ofThread() {
        return OF_THREAD.get();
    }

    /** Whether Sodium's builder has been seen to pass by the mixin: until then the shade goes into the colour. */
    public static boolean available() {
        return available;
    }

    public static void seen() {
        if (!available) available = true;
    }
}
