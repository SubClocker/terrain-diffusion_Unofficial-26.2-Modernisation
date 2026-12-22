package com.github.xandergos.terraindiffusionmc.client.foliage;

/** Takes the added quads, one at a time: the renderer in the game, a picture in tests. */
interface DetailQuads {
    /** One quad with its corners in the order top left, bottom left, bottom right, top right, as seen from its front. */
    final class Quad {
        final float[] x = new float[4], y = new float[4], z = new float[4];
        /** Texture position within the picture, 0..1, v from the top. */
        final float[] u = new float[4], v = new float[4];
        final int[] light = new int[4];
        /** Ambient occlusion and side shade, 0..1. */
        final float[] ao = new float[4];
        /** Colour that multiplies the texture (0xRRGGBB). */
        final int[] colour = new int[4];
        /** Which of the pictures. */
        int picture;
        /** Whether the block's own tint (biome colour) applies. */
        boolean tinted;
        /** Sways as a small plant does (its top edge only); leaf tufts sway as their block. */
        boolean plant;
    }

    void put(Quad quad);
}
