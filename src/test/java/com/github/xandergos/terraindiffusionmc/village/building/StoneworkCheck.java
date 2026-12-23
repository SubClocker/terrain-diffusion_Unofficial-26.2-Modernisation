package com.github.xandergos.terraindiffusionmc.village.building;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier.Province;
import net.minecraft.core.Direction;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.ZipFile;

/**
 * Self-checking test of {@link Stonework} (run its main; optional arguments: resource packs as zip files). The blocks of a mix
 * are close in brightness in the game's own textures and in every pack given; moss grows by its causes: none in a dry climate,
 * less under eaves, on the sunny side and higher up.
 */
public final class StoneworkCheck {
    /** Largest difference of lightness (CIE L*, 0..100) between two blocks of a mix; moss may be darker, as damp stone is. */
    private static final double SPREAD = 9.5, DAMP = 15;

    public static void main(String[] packs) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        System.exit(run(packs) ? 0 : 1);
    }

    public static boolean run(String[] packs) throws IOException {
        WarmthCheck.tags();
        boolean ok = brightness("the game", null);
        for (String p : packs) try (ZipFile z = new ZipFile(new File(p))) { ok &= brightness(new File(p).getName(), z); }
        Palette wet = new Palette("oak", "cobblestone", false, false, true, Province.ORDINARY, Tradition.WET_HILLS), dry = new Palette("acacia", "sandstone", true, false, false, Province.SANDSTONE, Tradition.DESERT);
        double foot = moss(wet, 0, Direction.NORTH, false), sun = moss(wet, 0, Direction.SOUTH, false), eaves = moss(wet, 2, Direction.NORTH, true), high = moss(wet, 3, Direction.NORTH, false), none = moss(dry, 0, Direction.NORTH, false);
        System.out.printf(java.util.Locale.ROOT, "moss on a wet coast: %.0f%% at the shaded foot, %.0f%% at the sunny foot, %.0f%% high up, %.0f%% under eaves; %.0f%% in the desert%n", foot * 100, sun * 100, high * 100, eaves * 100, none * 100);
        ok &= foot > sun && sun > high && high > eaves && none == 0;
        System.out.println(ok ? "ok" : "FAULT");
        return ok;
    }

    private static double moss(Palette p, int above, Direction out, boolean sheltered) {
        int n = 0, m = 0;
        for (int x = 0; x < 200; x++) for (int z = 0; z < 50; z++) {
            String b = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(Stonework.block(p, Stonework.Use.RUBBLE, Stonework.Form.FULL, x, 70 + above, z, above, Stonework.damp(p, above, out, sheltered, 99), 0).getBlock()).getPath();
            n++;
            if (b.contains("moss")) m++;
        }
        return m / (double) n;
    }

    private static boolean brightness(String name, ZipFile pack) throws IOException {
        boolean ok = true;
        double worst = 0;
        for (String[] mix : Stonework.mixes()) {
            double lo = 101, hi = -1, moss = Double.NaN;
            String a = "", b = "";
            for (String s : mix) {
                if (s.isEmpty()) continue;
                double l = lightness(pack, Stonework.full(s));
                if (Double.isNaN(l)) continue;
                if (s.contains("moss")) { moss = l; continue; }
                if (l < lo) { lo = l; a = s; }
                if (l > hi) { hi = l; b = s; }
            }
            if (moss > lo + SPREAD || moss < hi - DAMP) { ok = false; System.out.printf(java.util.Locale.ROOT, "  %s: moss (%.0f) on %s (%.0f to %.0f)%n", name, moss, mix[0], lo, hi); }
            worst = Math.max(worst, hi - lo);
            if (hi - lo > SPREAD) { ok = false; System.out.printf(java.util.Locale.ROOT, "  %s: %s (%.0f) beside %s (%.0f)%n", name, a, lo, b, hi); }
        }
        System.out.printf(java.util.Locale.ROOT, "%s: blocks of one mix differ by %.1f in lightness at most%n", name, worst);
        return ok;
    }

    private static double lightness(ZipFile pack, String block) throws IOException {
        String tex = switch (block) { case "smooth_sandstone" -> "sandstone_top"; case "smooth_red_sandstone" -> "red_sandstone_top"; default -> block; };
        String path = "assets/minecraft/textures/block/" + tex + ".png";
        try (InputStream in = pack == null ? StoneworkCheck.class.getClassLoader().getResourceAsStream(path) : pack.getEntry(path) == null ? null : pack.getInputStream(pack.getEntry(path))) {
            if (in == null) return Double.NaN;
            BufferedImage im = ImageIO.read(in);
            double y = 0;
            int n = 0, w = im.getWidth(), h = Math.min(im.getHeight(), w);
            for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) {
                int c = im.getRGB(i, j);
                y += 0.2126 * Math.pow((c >> 16 & 255) / 255.0, 2.2) + 0.7152 * Math.pow((c >> 8 & 255) / 255.0, 2.2) + 0.0722 * Math.pow((c & 255) / 255.0, 2.2);
                n++;
            }
            return 116 * Math.cbrt(y / n) - 16;
        }
    }
}
