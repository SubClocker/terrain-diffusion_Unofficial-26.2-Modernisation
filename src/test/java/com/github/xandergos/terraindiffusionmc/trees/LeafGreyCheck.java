package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.core.CrownPaint;

/**
 * Self-checking test (run its main) of how leaf textures are told apart: a grey that waits for its tint, also one with a
 * touch of colour, from leaves painted in their own colours. The colours are means of textures of the game and of packs.
 */
public class LeafGreyCheck {
    private static int fails;

    public static void main(String[] args) {
        grey("the game's birch", 130, 130, 130);
        grey("pinkish birch", 162, 141, 149);
        grey("bluish dark oak", 165, 164, 214);
        grey("reddish oak", 185, 177, 171);
        painted("green azalea", 100, 125, 38);
        painted("green bamboo", 125, 142, 62);
        painted("golden birch", 214, 170, 60);
        float[] none = CrownPaint.toGrey(new int[]{0x00FF0000});
        check("nothing but holes", none != null && none[0] == 1 && none[1] == 1 && none[2] == 1);
        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    private static void grey(String name, int r, int g, int b) {
        float[] f = CrownPaint.toGrey(new int[]{0xFF000000 | r << 16 | g << 8 | b, 0x00FFFFFF});
        float mean = (r + g + b) / 3f;
        check(name, f != null && Math.abs(r * f[0] - mean) < 0.01f && Math.abs(g * f[1] - mean) < 0.01f && Math.abs(b * f[2] - mean) < 0.01f);
    }

    private static void painted(String name, int r, int g, int b) {
        check(name, CrownPaint.toGrey(new int[]{0xFF000000 | r << 16 | g << 8 | b}) == null);
    }

    private static void check(String name, boolean ok) {
        if (!ok) fails++;
        System.out.println((ok ? "pass " : "FAIL ") + name);
    }
}
