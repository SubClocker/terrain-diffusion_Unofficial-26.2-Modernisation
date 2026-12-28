package com.github.xandergos.terraindiffusionmc.worldgen.rock;

import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.RockToday;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Draws a block of country cut open, once with today's layers and once with the {@link RockHistory}, on the same made-up
 * ground and to scale. From the model, not from the game.
 *
 * <pre>java ... RockPicture GAMEDIR out.png SEED [x z]      (metres; without a place it looks for one with folds and faults)</pre>
 */
public final class RockPicture {
    private static final double WIDE = 15_000, BACK = 8_000, LOW = -2_600, TURN = Math.toRadians(24), TILT = Math.toRadians(30);
    private static final int W = 1180, H = 720;

    public static void main(String[] a) throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        RockFieldCheck.gameDir(java.nio.file.Path.of(a[0]));
        java.lang.reflect.Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.setInt(null, 2);
        long seed = Long.parseLong(a[2]);
        RockHistory h = RockHistoryCheck.world(seed);
        double[] at = a.length > 4 ? new double[]{Double.parseDouble(a[3]), Double.parseDouble(a[4])} : look(h);
        double m = Rocks.metresPerBlock();
        RockField today = RockToday.under((x, z, out) -> {
            out[1] = (float) h.source.height(x * m, z * m);
            out[0] = (float) ground(h, x * m, z * m);
        });
        Map<RockKind, Integer> seen = new TreeMap<>();
        for (RockEvent e : h.events(at[0] + WIDE / 2, at[1] + BACK / 2)) {
            if (!(e instanceof RockCover)) System.out.println(e.getClass().getSimpleName() + " " + e.age + (e instanceof RockSlip s ? " " + s.kind + " slip " + s.slip : ""));
        }
        BufferedImage left = block(today, h, at[0], at[1], seen), right = block(h, h, at[0], at[1], seen);
        BufferedImage all = new BufferedImage(2 * W + 60, H + 210, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = all.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xF7F5F0));
        g.fillRect(0, 0, all.getWidth(), all.getHeight());
        g.drawImage(left, 20, 60, null);
        g.drawImage(right, W + 40, 60, null);
        g.setColor(new Color(0x222222));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 26));
        g.drawString("Rock under the ground today", 40, 42);
        g.drawString("New: rock that follows from a history", W + 60, 42);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 19));
        int x = 40, y = H + 90;
        for (RockKind k : seen.entrySet().stream().filter(e -> e.getValue() > 900).map(Map.Entry::getKey).toList()) {
            String name = k.name().charAt(0) + k.name().substring(1).toLowerCase(Locale.ROOT).replace('_', ' ');
            int w = g.getFontMetrics().stringWidth(name) + 52;
            if (x + w > all.getWidth() - 20) {
                x = 40;
                y += 32;
            }
            g.setColor(new Color(colour(k)));
            g.fillRect(x, y - 16, 24, 18);
            g.setColor(new Color(0x444444));
            g.drawRect(x, y - 16, 24, 18);
            g.drawString(name, x + 31, y);
            x += w;
        }
        g.drawString(String.format(Locale.ROOT, "Both: the same block of country, %.0f x %.0f km, cut %.1f km below the sea, heights to scale. Dark lines: faults. "
                + "Drawn from the model, not from the game; the ground is made up.", WIDE / 1000, BACK / 1000, -LOW / 1000), 40, H + 195);
        javax.imageio.ImageIO.write(all, "png", new java.io.File(a[1]));
        System.out.printf(Locale.ROOT, "drawn at %.0f %.0f%n", at[0], at[1]);
        System.exit(0);
    }

    /** Made-up ground: hills and valleys on the country's mean height, higher ones on higher land. */
    static double ground(RockHistory h, double x, double z) {
        double mean = h.source.height(x, z), sum = 0, size = 5120, high = 1;
        for (int i = 0; i < 5; i++) {
            double n = RockDice.noise(h.seed ^ 0x600 + i, x + 317 * i, z - 211 * i, size, 0);
            sum += high * (i < 3 ? 0.55 - 1.7 * Math.abs(n) : n * 0.6);
            size /= 2;
            high *= 0.48;
        }
        return mean + sum * (70 + 0.42 * Math.max(0, mean));
    }

    /** A place with folds, some faults and an intrusion on dry land. */
    private static double[] look(RockHistory h) {
        java.util.Random r = new java.util.Random(1);
        double best = -1;
        double[] at = {0, 0};
        for (int i = 0; i < 6000; i++) {
            double x = (r.nextDouble() - 0.5) * 2e6, z = (r.nextDouble() - 0.5) * 2e6, height = h.source.height(x, z);
            if (height < 250 || height > 1500) continue;
            RockEvent.Box b = new RockEvent.Box().set(x + 2000, -1500, z + 2000, x + WIDE - 2000, height, z + BACK - 2000);
            double mx = x + WIDE / 2, mz = z + BACK / 2, folds = 0, faults = 0, melt = 0;
            for (RockEvent e : h.events(mx, mz)) {
                if (e instanceof RockFolds f && Math.abs(f.ux) > 0.92) {
                    // the front cut goes across the belt, through its steep inner part
                    double u = ((mx - f.cx) * f.ux + (mz - f.cz) * f.uz - f.first) / (f.last - f.first), v = Math.abs((mx - f.cx) * f.vx + (mz - f.cz) * f.vz) / f.halfLength;
                    if (u > 0.25 && u < 0.5 && v < 0.4) folds = Math.max(folds, f.age < 110 ? 1 : 0.8);
                } else if (e instanceof RockSlip s && s.slip > 300 && s.crosses(b)) faults++;
                else if (e instanceof RockPluton && e.age > 110 && e.reaches(b)) melt = 1;
            }
            double value = 5 * folds + Math.min(3, faults) * 0.6 + 0.8 * melt;
            if (value > best) {
                best = value;
                at = new double[]{x, z};
            }
        }
        return at;
    }

    private static BufferedImage block(RockField f, RockHistory h, double x0, double z0, Map<RockKind, Integer> seen) {
        // looked at from the south and above, turned a little
        double cs = Math.cos(TURN), sn = Math.sin(TURN), ct = Math.cos(TILT), st = Math.sin(TILT);
        double[] go = {sn * ct, -st, -cs * ct}, right = {cs, 0, sn}, up = {sn * st, ct, -cs * st};
        int gw = (int) (WIDE / 20) + 2, gd = (int) (BACK / 20) + 2;
        double[][] ground = new double[gd][gw];
        double top = -1e9;
        for (int k = 0; k < gd; k++) for (int i = 0; i < gw; i++) top = Math.max(top, ground[k][i] = ground(h, x0 + i * 20, z0 + k * 20));
        double mx = WIDE / 2, my = (LOW + top) / 2, mz = BACK / 2;
        double aw = WIDE * cs + BACK * sn, ah = (top - LOW) * ct + (WIDE * sn + BACK * cs) * st, px = Math.max(aw / (W - 20), ah / (H - 10));
        int[] rgb = new int[W * H], layer = new int[W * H];
        boolean[] dark = new boolean[W * H];
        Rock r = new Rock();
        for (int v = 0; v < H; v++) {
            for (int u = 0; u < W; u++) {
                int q = v * W + u;
                double a = (u - W / 2.0) * px, b = (H / 2.0 - v) * px;
                double[] o = {mx + a * right[0] + b * up[0], my + a * right[1] + b * up[1], mz + a * right[2] + b * up[2]};
                double t0 = -1e9, t1 = 1e9;
                double[] lo = {0, LOW, 0}, hi = {WIDE, top + 1, BACK};
                int face = -1;
                for (int c = 0; c < 3; c++) {
                    double ta = (lo[c] - o[c]) / go[c], tb = (hi[c] - o[c]) / go[c];
                    if (Math.min(ta, tb) > t0) {
                        t0 = Math.min(ta, tb);
                        face = c;
                    }
                    t1 = Math.min(t1, Math.max(ta, tb));
                }
                if (t0 >= t1) {
                    rgb[q] = 0xF7F5F0;
                    continue;
                }
                double t = t0 + 0.01, x = 0, y = 0, z = 0;
                boolean hit = false, first = true;
                for (; t < t1; t += 12) {
                    x = o[0] + t * go[0];
                    y = o[1] + t * go[1];
                    z = o[2] + t * go[2];
                    if (y <= at(ground, x, z)) {
                        hit = true;
                        break;
                    }
                    first = false;
                }
                if (!hit) {
                    rgb[q] = 0xF7F5F0;
                    continue;
                }
                boolean cut = first && face != 1;
                double light;
                if (cut) light = face == 0 ? 0.8 : 1;
                else {
                    double back = t - 12;   // (closer to where the ray meets the ground)
                    for (int c = 0; c < 6; c++) {
                        double m = 0.5 * (back + t);
                        if (o[1] + m * go[1] <= at(ground, o[0] + m * go[0], o[2] + m * go[2])) t = m;
                        else back = m;
                    }
                    x = o[0] + t * go[0];
                    z = o[2] + t * go[2];
                    y = at(ground, x, z) - 2;
                    double sx = (at(ground, x + 30, z) - at(ground, x - 30, z)) / 60, sz = (at(ground, x, z + 30) - at(ground, x, z - 30)) / 60, l = Math.sqrt(1 + sx * sx + sz * sz);
                    light = 0.45 + 0.75 * Math.max(0, (0.5 * sx + 0.75 + 0.35 * sz) / l);
                }
                f.at(x0 + x, y, z0 + z, RockField.KIND | RockField.FAULT, r);
                seen.merge(r.kind, 1, Integer::sum);
                layer[q] = r.layer;
                dark[q] = r.faultDistance < 0.9 * px;
                // beds next to each other a little lighter and darker
                double shade = light * (0.93 + 0.14 * RockDice.unit(RockDice.mix(r.layer * 77L)));
                rgb[q] = tint(colour(r.kind), shade);
                if (!cut && y < 0) rgb[q] = mix(rgb[q], 0x3F6FA0, 0.55);
                if (cut) layer[q] |= 0x80000000;
            }
        }
        BufferedImage out = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        for (int v = 0; v < H; v++) {
            for (int u = 0; u < W; u++) {
                int q = v * W + u, c = rgb[q];
                if (dark[q]) c = 0x1E1A18;
                else if (layer[q] != 0 && u > 0 && v > 0 && (layer[q] & 0x7FFFFFFF) != 0 && layer[q] != layer[q - W] && layer[q - W] != 0) c = tint(c, 0.82);
                out.setRGB(u, v, c);
            }
        }
        return out;
    }

    private static double at(double[][] g, double x, double z) {
        double a = Math.max(0, Math.min(g[0].length - 1.001, x / 20)), b = Math.max(0, Math.min(g.length - 1.001, z / 20));
        int i = (int) a, k = (int) b;
        a -= i;
        b -= k;
        return (1 - b) * ((1 - a) * g[k][i] + a * g[k][i + 1]) + b * ((1 - a) * g[k + 1][i] + a * g[k + 1][i + 1]);
    }

    private static int tint(int c, double f) {
        int r = (int) Math.min(255, (c >> 16 & 255) * f), g = (int) Math.min(255, (c >> 8 & 255) * f), b = (int) Math.min(255, (c & 255) * f);
        return r << 16 | g << 8 | b;
    }

    private static int mix(int a, int b, double t) {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t), g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t), c = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | c;
    }

    /** Colours like those of geological maps: blue for lime, yellow for sand, green-grey for shale, red for granite, violet for gneiss. */
    private static int colour(RockKind k) {
        return switch (k) {
            case LIMESTONE -> 0x8FC1E3;
            case DOLOMITE -> 0x7FA6D6;
            case CHALK -> 0xDCEBEF;
            case MARL -> 0xB9CBC6;
            case GYPSUM -> 0xF0D9E6;
            case SALT -> 0xF7EEF2;
            case SANDSTONE -> 0xF0D58A;
            case ARKOSE -> 0xE8BE7E;
            case CONGLOMERATE -> 0xDDA25A;
            case RED_BEDS -> 0xC9775A;
            case SILTSTONE -> 0xC9C296;
            case SHALE -> 0x98A890;
            case COAL_MEASURES -> 0x6B6F6A;
            case MUDSTONE -> 0xA79F8E;
            case CLAY -> 0xB8A898;
            case BASALT -> 0x4F6B52;
            case ANDESITE -> 0x77907A;
            case RHYOLITE -> 0xD9A3A0;
            case TUFF -> 0xB6C79A;
            case VOLCANIC_BRECCIA -> 0x8E7F62;
            case GRANITE -> 0xE0686B;
            case GRANODIORITE -> 0xE8918A;
            case DIORITE -> 0xC27C93;
            case GABBRO -> 0x7E5A78;
            case DOLERITE -> 0x3F4A3C;
            case KIMBERLITE -> 0x5B7F8A;
            case SLATE -> 0x7C8799;
            case SCHIST -> 0xA596B8;
            case GNEISS -> 0xC7A9C9;
            case QUARTZITE -> 0xEBDCC0;
            case MARBLE -> 0xC4DDF2;
            case HORNFELS -> 0x8A6A60;
            case FAULT_ROCK -> 0x2C2624;
        };
    }
}
