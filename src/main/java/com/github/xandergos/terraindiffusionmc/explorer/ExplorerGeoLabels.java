package com.github.xandergos.terraindiffusionmc.explorer;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.GeneralPath;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Geographic names with cartographic symbols for the export pictures, drawn as vectors at the picture's own size.
 * <p>
 * The conventions are those of printed physical maps (Imhof 1975, "Positioning names on maps"; Swiss and US national
 * atlases): water names in blue italic, oceans and seas letter-spaced and the oceans in capitals, rivers lettered
 * along their course and read left to right; mountain ranges in letter-spaced capitals along the range's axis; peaks
 * with a filled triangle, the name beside it and the height under it, a point name preferring the right of its
 * symbol, then the left, above and below; continents in spaced bold capitals. Every name has a halo in the
 * background's tone, and bigger features win where names would collide (continents, oceans, seas, ranges, gulfs,
 * large lakes, islands, rivers, bays, then peaks). Two colour sets: ink on a halo of white for light pictures (relief,
 * physical, climate layers) and light text on a dark halo for dark imagery (satellite).
 */
final class ExplorerGeoLabels {
    private ExplorerGeoLabels() {}

    /** The categories of the export dialog, in its order. */
    static final List<String> CATEGORIES = List.of("peaks", "volcanoes", "ranges", "oceans", "gulfs", "lakes", "rivers", "landmasses");
    /** Layers that make a dark picture (light names with dark halos on them). */
    static final Set<String> DARK_BASES = Set.of("satellite", "satellite_clear", "daynight");

    enum Style { CONTINENT, ISLAND, PEAK, VOLCANO, RANGE, OCEAN, SEA, LAKE, RIVER, CUSTOM }

    enum Icon { NONE, PEAK, TOP, VOLCANO, LAKE }

    /** Colours of one picture type. */
    record Theme(boolean dark) {
        int fill(Style s) {
            if (dark) return switch (s) {
                case CONTINENT -> 0xffffffff;
                case ISLAND -> 0xfff6f0e4;
                case PEAK -> 0xfffbf0d6;
                case VOLCANO -> 0xffffd9c9;
                case RANGE -> 0xfff2dfbd;
                case OCEAN, SEA -> 0xffc6e2fb;
                case LAKE, RIVER -> 0xffaed6ff;
                case CUSTOM -> 0xffffffff;
            };
            return switch (s) {
                case CONTINENT -> 0xff2a1d12;
                case ISLAND -> 0xff3b2c1e;
                case PEAK -> 0xff4a2a08;
                case VOLCANO -> 0xff7f1d1d;
                case RANGE -> 0xff6a4524;
                case OCEAN -> 0xff174a86;
                case SEA -> 0xff1c5596;
                case LAKE, RIVER -> 0xff1d5fa8;
                case CUSTOM -> 0xff000000;
            };
        }

        int halo(Style s) {
            if (dark) return switch (s) {
                case OCEAN, SEA, LAKE, RIVER -> 0xc8061a34;
                default -> 0xc0140e08;
            };
            return switch (s) {
                case OCEAN, SEA, LAKE, RIVER -> 0xc8f2f8ff;
                default -> 0xd9ffffff;
            };
        }

        int sub(Style s) {
            if (s == Style.PEAK || s == Style.VOLCANO) return dark ? 0xffe6d7b4 : 0xff6b4a24;
            return fill(s);
        }

        String name() {
            return dark ? "dark (light names on dark halos, for satellite imagery)" : "light (dark names on white halos)";
        }
    }

    static final Theme LIGHT = new Theme(false), DARK = new Theme(true);

    /** A name to place: at a point (beside its symbol, or centred), or along a line of picture coordinates. */
    static final class Cand {
        double prio;
        String text, sub, category;
        float size, subSize;
        boolean bold, italic;
        /** Extra space between letters (px); NaN along a path: spread to fill part of the path. */
        float spacing;
        Style style = Style.CUSTOM;
        int fill, halo;   // CUSTOM only
        float x, y;
        /** 0 centred on (x, y), 1 starting at x, 2 a point name beside its symbol (tries four positions). */
        int anchor;
        float angle;
        float[] path;     // x, y pairs
        Icon icon = Icon.NONE;
        float iconR;
        boolean iconAlways;
    }

    /** A glyph laid out: its character, the middle of its baseline-centre line, the angle, the advance. */
    record Glyph(String ch, float x, float y, float a, float adv, float size, boolean sub) {}

    /** A placed name. */
    record Placed(Cand c, List<Glyph> glyphs, boolean textShown) {}

    // =========================================================================
    // Placement
    // =========================================================================

    private static final class Grid {
        final int cs = 64;
        final Map<Long, List<float[]>> cells = new HashMap<>();

        private long key(int i, int j) { return ((long) i << 32) ^ (j & 0xffffffffL); }

        boolean hits(float[] b) {
            for (int i = (int) Math.floor(b[0] / cs); i <= (int) Math.floor(b[2] / cs); i++)
                for (int j = (int) Math.floor(b[1] / cs); j <= (int) Math.floor(b[3] / cs); j++) {
                    List<float[]> l = cells.get(key(i, j));
                    if (l == null) continue;
                    for (float[] q : l) if (b[0] < q[2] && b[2] > q[0] && b[1] < q[3] && b[3] > q[1]) return true;
                }
            return false;
        }

        void add(float[] b) {
            for (int i = (int) Math.floor(b[0] / cs); i <= (int) Math.floor(b[2] / cs); i++)
                for (int j = (int) Math.floor(b[1] / cs); j <= (int) Math.floor(b[3] / cs); j++)
                    cells.computeIfAbsent(key(i, j), k -> new ArrayList<>()).add(b);
        }
    }

    private static final FontRenderContext FRC;
    static {
        BufferedImage s = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = s.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        FRC = g.getFontRenderContext();
        g.dispose();
    }

    static Font font(boolean bold, boolean italic, float size) {
        return new Font(Font.SANS_SERIF, (bold ? Font.BOLD : 0) | (italic ? Font.ITALIC : 0), 1).deriveFont(size);
    }

    private static float[] advances(Font f, String text) {
        float[] a = new float[text.length()];
        for (int i = 0; i < text.length(); i++) a[i] = (float) f.getStringBounds(text.substring(i, i + 1), FRC).getWidth();
        return a;
    }

    private static float width(float[] adv, float sp) {
        float w = 0;
        for (float v : adv) w += v + sp;
        return adv.length > 0 ? w - sp : 0;
    }

    /** Glyphs along a straight line from (x0, y) at angle a (the line is the glyphs' vertical middle). */
    private static List<Glyph> straight(String text, float[] adv, float sp, float x0, float y, float a, float size, boolean sub) {
        List<Glyph> g = new ArrayList<>();
        float s = 0, ca = (float) Math.cos(a), sa = (float) Math.sin(a);
        for (int i = 0; i < text.length(); i++) {
            float m = s + adv[i] / 2;
            g.add(new Glyph(text.substring(i, i + 1), x0 + m * ca, y + m * sa, a, adv[i], size, sub));
            s += adv[i] + sp;
        }
        return g;
    }

    /** Glyphs along a polyline, on its straightest stretch near the middle, read left to right; null if none fits. */
    private static List<Glyph> along(float[] P, String text, float[] adv, float sp, float size, int W, int H, boolean reversed) {
        int m = P.length / 2;
        if (m < 2) return null;
        float[] L = new float[m];
        for (int k = 1; k < m; k++) L[k] = L[k - 1] + (float) Math.hypot(P[2 * k] - P[2 * k - 2], P[2 * k + 1] - P[2 * k - 1]);
        float total = L[m - 1], tw = width(adv, sp);
        if (total < tw + size) return null;
        for (float f : new float[]{0.5f, 0.38f, 0.62f, 0.26f, 0.74f}) {
            float s0 = Math.max(size / 2, Math.min(total - tw - size / 2, total * f - tw / 2));
            List<Glyph> gl = new ArrayList<>();
            double turn = 0, a0 = Double.NaN;
            boolean ok = true;
            float s = s0;
            for (int i = 0; i < text.length(); i++) {
                float c = s + adv[i] / 2, win = Math.max(size * 0.6f, adv[i]);
                float[] p = at(P, L, c), pa = at(P, L, c - win), pb = at(P, L, c + win);
                double a = Math.atan2(pb[1] - pa[1], pb[0] - pa[0]);
                if (!Double.isNaN(a0)) {
                    double d = a - a0;
                    turn += Math.abs(Math.atan2(Math.sin(d), Math.cos(d)));
                }
                a0 = a;
                if (p[0] < 2 || p[1] < 2 || p[0] > W - 2 || p[1] > H - 2) { ok = false; break; }
                gl.add(new Glyph(text.substring(i, i + 1), p[0], p[1], (float) a, adv[i], size, false));
                s += adv[i] + sp;
            }
            if (!ok || turn > 1.1) continue;
            double sx = 0, sy = 0;
            for (Glyph g : gl) { sx += Math.cos(g.a()); sy += Math.sin(g.a()); }
            if (Math.abs(Math.atan2(sy, sx)) > Math.PI / 2) {
                if (reversed) return null;
                float[] R = new float[P.length];
                for (int k = 0; k < m; k++) { R[2 * k] = P[2 * (m - 1 - k)]; R[2 * k + 1] = P[2 * (m - 1 - k) + 1]; }
                return along(R, text, adv, sp, size, W, H, true);
            }
            return gl;
        }
        return null;
    }

    private static float[] at(float[] P, float[] L, float t) {
        int m = L.length;
        t = Math.max(0, Math.min(L[m - 1], t));
        int k = 1;
        while (k < m - 1 && L[k] < t) k++;
        float f = (t - L[k - 1]) / Math.max(1e-6f, L[k] - L[k - 1]);
        return new float[]{P[2 * k - 2] + (P[2 * k] - P[2 * k - 2]) * f, P[2 * k - 1] + (P[2 * k + 1] - P[2 * k - 1]) * f};
    }

    private static List<float[]> boxes(List<Glyph> gl, float pad) {
        List<float[]> out = new ArrayList<>();
        boolean flat = true;
        for (Glyph g : gl) if (Math.abs(g.a()) > 0.03) { flat = false; break; }
        if (flat) {   // one box per line
            Map<Boolean, float[]> by = new HashMap<>();
            for (Glyph g : gl) {
                float[] b = by.computeIfAbsent(g.sub(), k -> new float[]{Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE});
                b[0] = Math.min(b[0], g.x() - g.adv() / 2 - pad);
                b[2] = Math.max(b[2], g.x() + g.adv() / 2 + pad);
                b[1] = Math.min(b[1], g.y() - g.size() * 0.55f - pad);
                b[3] = Math.max(b[3], g.y() + g.size() * 0.55f + pad);
            }
            out.addAll(by.values());
            return out;
        }
        for (Glyph g : gl) {
            float r = Math.max(g.adv(), g.size()) * 0.55f + pad;
            out.add(new float[]{g.x() - r, g.y() - r, g.x() + r, g.y() + r});
        }
        return out;
    }

    /** The part of the picture that shows something: the globe's disc, a cut-out's shape. */
    interface Shown {
        boolean at(double x, double y);
    }

    private static boolean inside(List<float[]> bs, int W, int H, Shown shown) {
        for (float[] b : bs) if (!inside(b, W, H, shown)) return false;
        return true;
    }

    private static boolean inside(float[] b, int W, int H, Shown shown) {
        if (b[0] < 0 || b[1] < 0 || b[2] > W || b[3] > H) return false;
        return shown == null || (shown.at(b[0], b[1]) && shown.at(b[2], b[1]) && shown.at(b[0], b[3]) && shown.at(b[2], b[3]));
    }

    /**
     * Places the names, most important first; a name that would overlap one already placed, or not fit whole in the part
     * of the picture that shows something ({@code shown}, null: all of it), is left out.
     */
    static List<Placed> place(List<Cand> cands, int W, int H, Shown shown) {
        List<Cand> order = new ArrayList<>(cands);
        order.sort((a, b) -> Double.compare(b.prio, a.prio));
        Grid grid = new Grid();
        List<Placed> out = new ArrayList<>();
        int count = 0;
        for (Cand c : order) {
            if (c.text == null || c.text.isBlank() || ++count > 6000) continue;
            Font f = font(c.bold, c.italic, c.size);
            float[] adv = advances(f, c.text);
            float pad = c.size * 0.22f;
            List<Glyph> gl = null;
            List<float[]> bs = null;
            float[] iconBox = c.icon != Icon.NONE ? new float[]{c.x - c.iconR - 1, c.y - c.iconR - 1, c.x + c.iconR + 1, c.y + c.iconR + 1} : null;
            if (iconBox != null && !inside(iconBox, W, H, shown)) continue;
            if (c.path != null) {
                float sp = c.spacing;
                if (Float.isNaN(sp)) {   // spread over about 60 % of the line as it shows on the picture, within limits
                    float len = 0;
                    for (int k = 2; k + 1 < c.path.length; k += 2) len += (float) Math.hypot(c.path[k] - c.path[k - 2], c.path[k + 1] - c.path[k - 1]);
                    float base = width(adv, 0);
                    sp = c.text.length() > 1 ? Math.max(c.size * 0.15f, Math.min(c.size * 0.9f, (0.6f * len - base) / (c.text.length() - 1))) : 0;
                }
                gl = along(c.path, c.text, adv, sp, c.size, W, H, false);
                if (gl == null && Float.isNaN(c.spacing)) {   // too short for spaced letters on a curve: straight along its chord
                    float[] P = c.path;
                    float x0 = P[0], y0 = P[1], x1 = P[P.length - 2], y1 = P[P.length - 1];
                    float a = (float) Math.atan2(y1 - y0, x1 - x0);
                    if (Math.abs(a) > Math.PI / 2) a += (float) (a > 0 ? -Math.PI : Math.PI);
                    float sp2 = c.size * 0.15f, tw = width(adv, sp2);
                    float mx = (x0 + x1) / 2, my = (y0 + y1) / 2;
                    if (Math.hypot(x1 - x0, y1 - y0) >= 0.7 * tw) gl = straight(c.text, adv, sp2, mx - tw / 2 * (float) Math.cos(a), my - tw / 2 * (float) Math.sin(a), a, c.size, false);
                }
                if (gl == null) continue;
                bs = boxes(gl, pad);
                if (!inside(bs, W, H, shown) || anyHit(grid, bs)) continue;
            } else if (c.anchor == 2) {
                float sp = c.spacing, tw = width(adv, sp);
                float[] sadv = c.sub != null ? advances(font(false, false, c.subSize), c.sub) : null;
                float sw = sadv != null ? width(sadv, 0) : 0, bw = Math.max(tw, sw);
                float lh = c.size * 1.08f, bh = lh + (sadv != null ? c.subSize * 1.05f : 0);
                float gap = c.iconR + c.size * 0.3f;
                // right, left, above, below the symbol
                float[][] pos = {{c.x + gap, c.y - bh / 2, 0}, {c.x - gap - bw, c.y - bh / 2, 1}, {c.x - bw / 2, c.y - gap - bh, 2}, {c.x - bw / 2, c.y + gap, 2}};
                for (float[] ps : pos) {
                    float xL = ps[0], yT = ps[1];
                    float nx = ps[2] == 1 ? xL + bw - tw : ps[2] == 2 ? xL + (bw - tw) / 2 : xL;
                    List<Glyph> g = new ArrayList<>(straight(c.text, adv, sp, nx, yT + lh / 2, 0, c.size, false));
                    if (sadv != null) {
                        float sx = ps[2] == 1 ? xL + bw - sw : ps[2] == 2 ? xL + (bw - sw) / 2 : xL;
                        g.addAll(straight(c.sub, sadv, 0, sx, yT + lh + c.subSize * 0.5f, 0, c.subSize, true));
                    }
                    List<float[]> b = boxes(g, pad);
                    if (iconBox != null) b.add(iconBox);
                    if (inside(b, W, H, shown) && !anyHit(grid, b)) { gl = g; bs = b; break; }
                }
                if (gl == null) {
                    if (c.iconAlways && iconBox != null && !grid.hits(iconBox)) {
                        grid.add(iconBox);
                        out.add(new Placed(c, List.of(), false));
                    }
                    continue;
                }
            } else {
                float sp = c.spacing, tw = width(adv, sp);
                float ca = (float) Math.cos(c.angle), sa = (float) Math.sin(c.angle);
                float x0 = c.anchor == 0 ? c.x - tw / 2 * ca : c.x, y0 = c.anchor == 0 ? c.y - tw / 2 * sa : c.y;
                if (c.anchor == 0 && c.angle == 0 && tw < W - 12) x0 = Math.max(6, Math.min(W - tw - 6, x0));   // slide a centred name in
                boolean ok = false;
                // a centred name past the edge of the globe or the cut-out: up to half its length to either side
                float[] shifts = shown != null && c.anchor == 0 && c.angle == 0 ? SHIFTS : NO_SHIFT;
                for (float sh : shifts) {
                    gl = straight(c.text, adv, sp, x0 + sh * tw, y0, c.angle, c.size, false);
                    bs = boxes(gl, pad);
                    if (inside(bs, W, H, shown)) { ok = true; break; }
                }
                if (!ok || anyHit(grid, bs)) continue;
            }
            for (float[] b : bs) grid.add(b);
            out.add(new Placed(c, gl, true));
        }
        return out;
    }

    private static final float[] NO_SHIFT = {0}, SHIFTS = {0, 0.15f, -0.15f, 0.3f, -0.3f, 0.5f, -0.5f};

    private static boolean anyHit(Grid g, List<float[]> bs) {
        for (float[] b : bs) if (g.hits(b)) return true;
        return false;
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    /** Rasterises the placed names in a theme: one sprite each (text with its halo, and its symbol). */
    static List<ExplorerExport.Sprite> render(List<Placed> placed, Theme th) {
        List<ExplorerExport.Sprite> out = new ArrayList<>();
        Map<String, Font> fonts = new HashMap<>();
        for (Placed p : placed) {
            Cand c = p.c();
            GeneralPath text = new GeneralPath(), sub = new GeneralPath();
            for (Glyph g : p.glyphs()) {
                String fk = (g.sub() ? "s" : c.bold ? "b" : "n") + (c.italic && !g.sub() ? "i" : "") + g.size();
                Font f = fonts.computeIfAbsent(fk, k -> font(c.bold && !g.sub(), c.italic && !g.sub(), g.size()));
                GlyphVector gv = f.createGlyphVector(FRC, g.ch());
                AffineTransform at = new AffineTransform();
                at.translate(g.x(), g.y());
                at.rotate(g.a());
                at.translate(-g.adv() / 2, g.size() * 0.36f);
                (g.sub() ? sub : text).append(at.createTransformedShape(gv.getOutline()), false);
            }
            Shape icon = iconShape(c);
            Rectangle2D b = null;
            if (!p.glyphs().isEmpty()) {
                b = text.getBounds2D();
                if (sub.getCurrentPoint() != null) b = b.createUnion(sub.getBounds2D());
            }
            if (icon != null) b = b == null ? icon.getBounds2D() : b.createUnion(icon.getBounds2D());
            if (b == null) continue;
            float halo = Math.max(1.5f, c.size * 0.17f);
            int pad = (int) Math.ceil(halo + Math.max(2, c.iconR * 0.3f)) + 2;
            int x0 = (int) Math.floor(b.getX()) - pad, y0 = (int) Math.floor(b.getY()) - pad;
            int w = (int) Math.ceil(b.getWidth()) + 2 * pad + 1, h = (int) Math.ceil(b.getHeight()) + 2 * pad + 1;
            if (w <= 0 || h <= 0 || (long) w * h > 16_000_000L) continue;
            BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.translate(-x0, -y0);
            int fill = c.style == Style.CUSTOM ? c.fill : th.fill(c.style), hal = c.style == Style.CUSTOM ? c.halo : th.halo(c.style);
            if (icon != null) drawIcon(g, c, icon, th);
            BasicStroke st = new BasicStroke(2 * halo, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
            g.setStroke(st);
            g.setColor(new Color(hal, true));
            g.draw(text);
            g.draw(sub);
            g.setColor(new Color(fill, true));
            g.fill(text);
            g.setColor(new Color(c.style == Style.CUSTOM ? c.fill : th.sub(c.style), true));
            g.fill(sub);
            g.dispose();
            out.add(new ExplorerExport.Sprite(x0, y0, w, h, img.getRGB(0, 0, w, h, null, 0, w)));
        }
        return out;
    }

    /** The symbol's outline at its place (null: none). */
    static Shape iconShape(Cand c) {
        float x = c.x, y = c.y, r = c.iconR;
        return switch (c.icon) {
            case NONE -> null;
            case PEAK, TOP -> tri(x, y, r);
            case VOLCANO -> {   // a truncated cone with a crater notch in its top
                Path2D.Float p = new Path2D.Float();
                p.moveTo(x - r, y + r * 0.75f);
                p.lineTo(x + r, y + r * 0.75f);
                p.lineTo(x + r * 0.38f, y - r * 0.8f);
                p.lineTo(x + r * 0.16f, y - r * 0.8f);
                p.lineTo(x, y - r * 0.42f);
                p.lineTo(x - r * 0.16f, y - r * 0.8f);
                p.lineTo(x - r * 0.38f, y - r * 0.8f);
                p.closePath();
                yield p;
            }
            case LAKE -> new Ellipse2D.Float(x - r, y - r * 0.62f, 2 * r, 1.24f * r);
        };
    }

    private static Shape tri(float x, float y, float r) {
        Path2D.Float p = new Path2D.Float();
        p.moveTo(x, y - r);
        p.lineTo(x + r * 0.95f, y + r * 0.7f);
        p.lineTo(x - r * 0.95f, y + r * 0.7f);
        p.closePath();
        return p;
    }

    private static void drawIcon(Graphics2D g, Cand c, Shape s, Theme th) {
        float r = c.iconR, lw = Math.max(1f, r * 0.22f);
        int edge = th.dark ? 0xf0ffffff : 0xf2ffffff;
        int fill = switch (c.icon) {
            case PEAK -> th.dark ? 0xff7a4a22 : 0xff5b3a1c;
            case TOP -> 0xff5b3a1c;
            case VOLCANO -> 0xffc0392b;
            case LAKE -> 0xff4f9ae8;
            default -> 0xff000000;
        };
        g.setStroke(new BasicStroke(lw * 2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(th.dark ? 0x90000000 : 0x50000000, true));   // a soft shadow edge so the symbol holds on any ground
        g.draw(s);
        g.setColor(new Color(fill, true));
        g.fill(s);
        g.setStroke(new BasicStroke(lw, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(edge, true));
        g.draw(s);
        if (c.icon == Icon.TOP) {   // the highest of a continent: a gold dot in the triangle
            float d = r * 0.42f;
            g.setColor(new Color(0xfff3c14b, true));
            g.fill(new Ellipse2D.Float(c.x - d / 2, c.y - d * 0.1f, d, d));
        }
        if (c.icon == Icon.LAKE) {   // two ripples
            g.setStroke(new BasicStroke(Math.max(0.8f, r * 0.14f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0xe6ffffff, true));
            for (float dy : new float[]{-r * 0.18f, r * 0.2f}) {
                Path2D.Float w = new Path2D.Float();
                w.moveTo(c.x - r * 0.55f, c.y + dy);
                w.quadTo(c.x - r * 0.28f, c.y + dy - r * 0.16f, c.x, c.y + dy);
                w.quadTo(c.x + r * 0.28f, c.y + dy + r * 0.16f, c.x + r * 0.55f, c.y + dy);
                g.draw(w);
            }
        }
    }

    // =========================================================================
    // The planet's names as candidates
    // =========================================================================

    private static String elevText(double m) {
        return String.format(Locale.ROOT, "%,d m", Math.round(m));
    }

    private static float clamp(double v, double a, double b) {
        return (float) Math.max(a, Math.min(b, v));
    }

    /** A point on the picture (null off it). */
    private static float[] pt(ExplorerExport.Proj p, double lat, double lon) {
        double[] q = ExplorerExport.geoAt(p, lat, lon), s = p.fwd(q[0], q[1]);
        if (s == null || s[0] < -2 || s[1] < -2 || s[0] > p.w + 2 || s[1] > p.h + 2) return null;
        return new float[]{(float) s[0], (float) s[1]};
    }

    /**
     * A polyline (x, y pairs) rounded by Chaikin's corner cutting (1974), n times, ends kept: the planet grid's rivers run
     * cell to cell in steps of 45 degrees, which read as stairs once a picture zooms in.
     */
    static float[] chaikin(float[] P, int n) {
        for (int it = 0; it < n && P.length >= 6; it++) {
            int m = P.length / 2;
            float[] Q = new float[(2 * (m - 1) + 2) * 2];
            int k = 0;
            Q[k++] = P[0]; Q[k++] = P[1];
            for (int i = 0; i + 1 < m; i++) {
                float x0 = P[2 * i], y0 = P[2 * i + 1], x1 = P[2 * i + 2], y1 = P[2 * i + 3];
                Q[k++] = 0.75f * x0 + 0.25f * x1; Q[k++] = 0.75f * y0 + 0.25f * y1;
                Q[k++] = 0.25f * x0 + 0.75f * x1; Q[k++] = 0.25f * y0 + 0.75f * y1;
            }
            Q[k++] = P[P.length - 2]; Q[k++] = P[P.length - 1];
            P = Q;
        }
        return P;
    }

    /** The longest unbroken run of a geographic path (lat, lon pairs) on the picture, as x, y pairs. */
    static float[] screenPath(ExplorerExport.Proj p, float[] latLon) {
        List<float[]> best = new ArrayList<>(), cur = new ArrayList<>();
        double lim = Math.max(p.w, p.h) * 0.25;
        float[] prev = null;
        for (int i = 0; i + 1 < latLon.length; i += 2) {
            double[] q = ExplorerExport.geoAt(p, latLon[i], latLon[i + 1]), s = p.fwd(q[0], q[1]);
            float[] v = s == null ? null : new float[]{(float) s[0], (float) s[1]};
            boolean on = v != null && v[0] > -p.w * 0.5 && v[1] > -p.h * 0.5 && v[0] < p.w * 1.5 && v[1] < p.h * 1.5;
            if (!on || (prev != null && Math.hypot(v[0] - prev[0], v[1] - prev[1]) > lim)) {
                if (cur.size() > best.size()) best = cur;
                cur = new ArrayList<>();
            }
            if (on) cur.add(v);
            prev = v;
        }
        if (cur.size() > best.size()) best = cur;
        float[] out = new float[best.size() * 2];
        for (int i = 0; i < best.size(); i++) { out[2 * i] = best.get(i)[0]; out[2 * i + 1] = best.get(i)[1]; }
        return out;
    }

    /** A line (x, y, x, y, ...) evened out six times, but for its ends and the points {@code fixed}. */
    private static float[] calm(float[] P, boolean[] fixed) {
        for (int n = 0; n < 6; n++) {
            float[] Q = P.clone();
            for (int i = 2; i + 3 < P.length; i++) if (fixed == null || !fixed[i / 2]) Q[i] = (P[i - 2] + 2 * P[i] + P[i + 2]) / 4;
            P = Q;
        }
        return P;
    }

    /** Points of a line at equal steps along it, and its last one. */
    private static float[] spaced(float[] P, float step) {
        List<Float> out = new ArrayList<>(List.of(P[0], P[1]));
        double left = step;
        for (int i = 2; i + 1 < P.length; i += 2) {
            double dx = P[i] - P[i - 2], dy = P[i + 1] - P[i - 1], len = Math.hypot(dx, dy), t = left;
            for (; t <= len; t += step) {
                out.add((float) (P[i - 2] + dx * t / len));
                out.add((float) (P[i - 1] + dy * t / len));
            }
            left = t - len;
        }
        out.add(P[P.length - 2]);
        out.add(P[P.length - 1]);
        float[] r = new float[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** The names of the world's own rivers, along the part of their course the picture shows at their size. */
    static void collectWorldRivers(ExplorerExport.Proj p, ExplorerRivers.Picture world, java.util.function.BiFunction<Double, Double, double[]> place,
                                   float u, float riverMin, List<Cand> out) {
        double lim = Math.max(p.w, p.h) * 0.25;
        for (Object o : world.rivers) {
            Map<?, ?> r = (Map<?, ?>) o;
            List<float[]> best = new ArrayList<>(), cur = new ArrayList<>();
            float[] prev = null;
            for (Object v : (List<?>) r.get("points")) {
                List<?> q = (List<?>) v;
                boolean laid = q.size() > 3 && q.get(3).equals(1);
                if (((Number) q.get(2)).doubleValue() < riverMin || q.size() > 3 && !laid) continue;   // (too small, or not there on the ground)
                double[] s = p.fwd2(place.apply(((Number) q.get(0)).doubleValue(), ((Number) q.get(1)).doubleValue()));
                float[] t = s == null || s[0] < 0 || s[1] < 0 || s[0] > p.w || s[1] > p.h ? null : new float[]{(float) s[0], (float) s[1], laid ? 1f : 0f};
                if (t == null || prev != null && Math.hypot(t[0] - prev[0], t[1] - prev[1]) > lim) {
                    if (cur.size() > best.size()) best = cur;
                    cur = new ArrayList<>();
                }
                if (t != null) cur.add(t);
                prev = t;
            }
            if (cur.size() > best.size()) best = cur;
            if (best.size() < 2) continue;
            // the network's steps evened out: a name needs a calm line. Where the river's course on the ground is known, the
            // steps stay clear of it, and its bends are then evened out at the size of the letters
            float[] P = new float[best.size() * 2];
            boolean[] fixed = new boolean[best.size()];
            boolean any = false;
            for (int i = 0; i < best.size(); i++) {
                P[2 * i] = best.get(i)[0];
                P[2 * i + 1] = best.get(i)[1];
                any |= fixed[i] = best.get(i)[2] > 0;
            }
            P = calm(P, fixed);
            if (any) P = calm(spaced(P, 9 * u), null);
            if (P.length < 4) continue;
            double len = 0;
            for (int i = 2; i + 1 < P.length; i += 2) len += Math.hypot(P[i] - P[i - 2], P[i + 1] - P[i - 1]);
            if (len < 60 * u) continue;
            Cand c = new Cand();
            c.category = "rivers";
            c.text = (String) r.get("name");
            c.italic = true;
            c.size = u * 10;
            c.spacing = u * 0.6f;
            c.style = Style.RIVER;
            c.path = P;
            c.prio = 652 + 10 * Math.log10(Math.max(1, ((Number) r.get("q")).doubleValue())) / 5;
            out.add(c);
        }
    }

    /**
     * The names of the categories asked for, as candidates; the main stems of the named rivers as lines when
     * {@code riverLines} (the picture has no rivers of its own). u: the picture's scale of type (1 at 2048 px);
     * kmPx: km per picture pixel at its centre.
     */
    static void collect(ExplorerExport.Proj p, Set<String> cats, ExplorerFeatures.Features f, Map<String, String> names, float u,
                        double kmPx, boolean riverLines, ExplorerRivers.Picture world, float riverMin, List<Cand> out, List<ExplorerExport.Seg> segs) {
        double kmU = kmPx * u;   // km per pixel of type
        // where a landmass or a basin covers part of the picture but its own label point is off it, the name goes to its
        // visible point farthest from the coast
        Map<Integer, float[]> landVis = new HashMap<>(), basinVis = new HashMap<>();
        {
            int step = Math.max(6, Math.round(Math.max(p.w, p.h) / 128f));
            double[] ll = new double[2];
            for (int y = step / 2; y < p.h; y += step)
                for (int x = step / 2; x < p.w; x += step) {
                    if (!p.inv(x + 0.5, y + 0.5, ll)) continue;
                    double[] g = p.geo ? ll : ExplorerRaster.geoOfNative(ll[0], ll[1]);
                    int c = f.cellAt(g[0], g[1]);
                    Map<Integer, float[]> m = f.land[c] >= 0 ? landVis : f.basin[c] >= 0 ? basinVis : null;
                    if (m == null) continue;
                    int id = f.land[c] >= 0 ? f.land[c] : f.basin[c];
                    float[] b = m.computeIfAbsent(id, k -> new float[]{-1, 0, 0, 0});   // best coast distance, x, y, samples
                    b[3]++;
                    if (f.coastDist[c] > b[0]) { b[0] = f.coastDist[c]; b[1] = x; b[2] = y; }
                }
            float need = (float) Math.pow(36 * u / step, 2);   // samples: about a 36 px square of type
            landVis.values().removeIf(b -> b[3] < need);
            basinVis.values().removeIf(b -> b[3] < need);
        }
        if (cats.contains("landmasses")) for (ExplorerFeatures.Landmass l : f.landmasses) {
            if (l.areaKm2 < 2000 && !names.containsKey(l.fid)) continue;
            double px = Math.sqrt(l.areaKm2) / kmU;
            if (!l.continent && px < 14) continue;
            ExplorerFeatures.Place at = l.inner != null ? l.inner : l.centroid;
            float[] s = pt(p, at.lat(), at.lon());
            if (s == null && landVis.containsKey(l.id)) s = new float[]{landVis.get(l.id)[1], landVis.get(l.id)[2]};
            if (s == null) continue;
            String nm = names.getOrDefault(l.fid, ExplorerFeatures.generated(l));
            Cand c = new Cand();
            c.category = "landmasses";
            c.x = s[0]; c.y = s[1]; c.anchor = 0;
            if (l.continent) {
                c.text = nm.toUpperCase(Locale.ROOT);
                c.size = u * clamp(12 + px / 60, 14, 24);
                c.bold = true;
                c.spacing = c.size * 0.28f;
                c.style = Style.CONTINENT;
                c.prio = 1000 + Math.log10(l.areaKm2);
            } else {
                c.text = nm;
                c.size = u * clamp(9 + px / 30, 10, 13);
                c.style = Style.ISLAND;
                c.prio = 600 + 10 * Math.log10(l.areaKm2);
            }
            out.add(c);
        }
        if (cats.contains("landmasses") && kmU < 1) for (ExplorerAtolls.Atoll a : ExplorerAtolls.all(f)) {   // (only where a ring is larger than a dot)
            float[] s = pt(p, a.at().lat(), a.at().lon());
            if (s == null) continue;
            Cand c = new Cand();
            c.category = "landmasses";
            c.text = a.name(names);
            c.x = s[0]; c.y = s[1]; c.anchor = 0;
            c.size = u * 9;
            c.style = Style.ISLAND;
            c.prio = 420;
            out.add(c);
        }
        if (cats.contains("oceans")) for (ExplorerFeatures.Basin b : f.basins) {
            if (b.areaKm2 < 1e6 && !names.containsKey(b.fid)) continue;
            float[] s = pt(p, b.inner.lat(), b.inner.lon());
            if (s == null && basinVis.containsKey(b.id)) s = new float[]{basinVis.get(b.id)[1], basinVis.get(b.id)[2]};
            if (s == null) continue;
            boolean ocean = b.areaKm2 > 1e7;
            double px = Math.sqrt(b.areaKm2) / kmU;
            Cand c = new Cand();
            c.category = "oceans";
            String nm = names.getOrDefault(b.fid, ExplorerFeatures.generated(b));
            c.text = ocean ? nm.toUpperCase(Locale.ROOT) : nm;
            c.italic = true;
            c.size = ocean ? u * clamp(12 + px / 80, 14, 20) : u * 12.5f;
            c.spacing = c.size * (ocean ? 0.4f : 0.16f);
            c.style = ocean ? Style.OCEAN : Style.SEA;
            c.prio = (ocean ? 950 : 880) + Math.log10(b.areaKm2);
            c.x = s[0]; c.y = s[1]; c.anchor = 0;
            out.add(c);
        }
        for (ExplorerFeatures.Gulf g : f.gulfs) {
            boolean sea = g.type.equals("sea");
            if (!cats.contains(sea ? "oceans" : "gulfs")) continue;
            double px = Math.sqrt(g.areaKm2) / kmU;
            if (px < (sea ? 10 : 7) && !names.containsKey(g.fid)) continue;
            float[] s = pt(p, g.at.lat(), g.at.lon());
            if (s == null) continue;
            Cand c = new Cand();
            c.category = sea ? "oceans" : "gulfs";
            c.text = names.getOrDefault(g.fid, ExplorerFeatures.generated(g));
            c.italic = true;
            c.size = u * (sea ? 12 : g.type.equals("gulf") ? 11 : 10);
            c.spacing = sea || g.type.equals("gulf") ? c.size * 0.12f : 0;
            c.style = Style.SEA;
            c.prio = (sea ? 870 : g.type.equals("gulf") ? 820 : 600) + Math.log10(g.areaKm2);
            c.x = s[0]; c.y = s[1]; c.anchor = 0;
            out.add(c);
        }
        if (cats.contains("ranges")) for (ExplorerFeatures.Range r : f.ranges) {
            double px = r.lengthKm / kmU;
            if (px < 40 && !names.containsKey(r.fid)) continue;
            float[] P = screenPath(p, r.spine);
            if (P.length < 4) continue;
            Cand c = new Cand();
            c.category = "ranges";
            c.text = names.getOrDefault(r.fid, ExplorerFeatures.generated(r)).toUpperCase(Locale.ROOT);
            c.size = u * clamp(9 + Math.sqrt(r.areaKm2) / kmU / 45, 10, 15);
            c.spacing = Float.NaN;
            c.style = Style.RANGE;
            c.path = P;
            c.prio = 840 + Math.log10(r.areaKm2);
            out.add(c);
        }
        // a map names its larger lakes only: the largest few dozen on the picture (30 for a 2048 px square, in proportion
        // to its area); a renamed lake always competes
        int lakeCap = (int) Math.max(12, Math.round(30.0 * p.w * p.h / (2048.0 * 2048.0))), nLakes = 0;
        List<ExplorerFeatures.Lake> bySize = new ArrayList<>(f.lakes);
        bySize.sort((a, b) -> Double.compare(b.areaKm2, a.areaKm2));
        if (cats.contains("lakes")) for (ExplorerFeatures.Lake l : bySize) {
            double px = Math.sqrt(l.areaKm2) / kmU;
            boolean named = names.containsKey(l.fid);
            if (!named && (px < 3 || nLakes >= lakeCap)) continue;
            float[] s = pt(p, l.at.lat(), l.at.lon());
            if (s == null) continue;
            if (!named) nLakes++;
            Cand c = new Cand();
            c.category = "lakes";
            c.text = names.getOrDefault(l.fid, ExplorerFeatures.generated(l));
            c.italic = true;
            c.size = u * clamp(9 + px / 40, 9.5, 12);
            c.style = Style.LAKE;
            c.icon = Icon.LAKE;
            c.iconR = u * clamp(3.5 + px / 12, 4, 7);
            c.x = s[0]; c.y = s[1]; c.anchor = 2;
            c.prio = px >= 18 ? 760 + Math.log10(l.areaKm2) : 500 + 10 * Math.log10(l.areaKm2);
            out.add(c);
        }
        if (cats.contains("rivers")) for (ExplorerFeatures.River r : f.rivers) {
            double px = r.lengthKm / kmU, w = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.width((float) r.dischargeM3s);
            if (px < 30 || w < riverMin) continue;
            double[] mid = ExplorerRaster.nativeOfGeo(r.path[r.path.length / 4 * 2], r.path[r.path.length / 4 * 2 + 1]);
            if (world != null && world.knows(mid[0], mid[1])) continue;   // the world's own river there has its own name
            float[] P = chaikin(screenPath(p, r.path), 3);
            if (P.length < 4) continue;
            if (riverLines) for (int i = 2; i + 1 < P.length; i += 2)
                segs.add(new ExplorerExport.Seg(P[i - 2], P[i - 1], P[i], P[i + 1], (float) (u * 0.7 * ExplorerRivers.line(w, kmU)), 0xa04a8cd7));
            if (px < 60) continue;
            Cand c = new Cand();
            c.category = "rivers";
            c.text = names.getOrDefault(r.fid, ExplorerFeatures.generated(r));
            c.italic = true;
            c.size = u * 10;
            c.spacing = u * 0.6f;
            c.style = Style.RIVER;
            c.path = P;
            c.prio = 650 + 10 * Math.log10(Math.max(1, r.dischargeM3s)) / 5;
            out.add(c);
        }
        java.util.Set<String> tops = new java.util.HashSet<>();
        for (ExplorerFeatures.Landmass l : f.landmasses) if (l.continent) {
            ExplorerFeatures.Summit best = null;
            for (ExplorerFeatures.Summit s : f.summits) if (s.land == l.id && (best == null || s.at.elev() > best.at.elev())) best = s;
            if (best != null) tops.add(best.fid);
        }
        if (cats.contains("peaks")) {
            double minProm = Math.max(ExplorerFeatures.SUMMIT_MIN_PROMINENCE, Math.min(1500, kmU * 50));
            for (ExplorerFeatures.Summit s : f.summits) {
                boolean top = tops.contains(s.fid);
                if (!top && s.prominence < minProm && !names.containsKey(s.fid)) continue;
                float[] q = pt(p, s.at.lat(), s.at.lon());
                if (q == null) continue;
                Cand c = new Cand();
                c.category = "peaks";
                c.text = names.getOrDefault(s.fid, ExplorerFeatures.generated(s));
                c.sub = elevText(s.at.elev());
                c.size = u * 9.5f;
                c.subSize = u * 8;
                c.style = Style.PEAK;
                c.icon = top ? Icon.TOP : Icon.PEAK;
                c.iconR = u * (top ? 6.5f : 3.6f + (float) Math.min(1.8, s.prominence / 2500));
                c.iconAlways = top;
                c.x = q[0]; c.y = q[1]; c.anchor = 2;
                c.prio = (top ? 640 : 400) + Math.min(150, s.prominence / 40);
                out.add(c);
            }
        }
        if (cats.contains("volcanoes")) ExplorerVolcanoes.look(f);
        if (cats.contains("volcanoes")) for (ExplorerFeatures.Volcano v : f.volcanoes) {
            if (!ExplorerVolcanoes.mount(v)) continue;   // only what stands there as a mountain is lettered as one; the rest is in the GeoJSON
            ExplorerFeatures.Place top = v.top;
            float[] q = pt(p, top.lat(), top.lon());
            if (q == null) continue;
            Cand c = new Cand();
            c.category = "volcanoes";
            c.text = names.getOrDefault(v.fid, ExplorerFeatures.generated(v));
            c.sub = elevText(top.elev());
            c.size = u * 9;
            c.subSize = u * 7.5f;
            c.style = Style.VOLCANO;
            c.icon = Icon.VOLCANO;
            c.iconR = u * 4.6f;
            c.iconAlways = true;
            c.x = q[0]; c.y = q[1]; c.anchor = 2;
            c.prio = 450 + top.elev() / 1000;
            out.add(c);
        }
    }

    // =========================================================================
    // The world's own lakes in a box
    // =========================================================================

    /** A lake of the world's drainage network: label point and lowest cell (native i, j), area, generated id. */
    record WorldLake(String fid, double i, double j, double areaKm2, int cells, double level) {}

    /**
     * The lakes the game carves in a native box: connected cells of the world's drainage network flagged as lake
     * (filled more than 3 m above their valley floor, {@link com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork}),
     * the same lakes as the explorer's "Rivers & lakes" layer at its 7.7 km cells. Null when the box holds more than
     * maxCells cells or the world has no rivers. Each lake's id is the block position of its lowest cell.
     */
    static List<WorldLake> worldLakes(double i0, double j0, double i1, double j1, int maxCells) throws Exception {
        int C = ExplorerRaster.CELL;
        int ci0 = (int) Math.floor(i0 / C) - 1, ci1 = (int) Math.ceil(i1 / C) + 1, cj0 = (int) Math.floor(j0 / C) - 1, cj1 = (int) Math.ceil(j1 / C) + 1;
        int ny = ci1 - ci0, nx = cj1 - cj0;
        if (ny <= 0 || nx <= 0 || (long) nx * ny > maxCells) return null;
        boolean planet = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.active();
        int[] fl = new int[nx * ny];
        float[] p5 = new float[nx * ny], lvl = new float[nx * ny];
        Boolean ok = com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider.withHydro(net -> {
            if (net == null) return false;
            for (int r = 0; r < ny; r++)
                for (int q = 0; q < nx; q++) {
                    int cj = cj0 + q;
                    if (planet) cj = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.wrap(cj, com.github.xandergos.terraindiffusionmc.world.WorldPlanet.PERIOD_CELLS);
                    var c = net.cell(ci0 + r, cj);
                    fl[r * nx + q] = c.flags();
                    p5[r * nx + q] = c.p5();
                    lvl[r * nx + q] = c.level();
                }
            return true;
        });
        if (ok == null || !ok) return null;
        int LAKE = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.LAKE, SEA = com.github.xandergos.terraindiffusionmc.hydro.HydroNetwork.SEA;
        int sc = com.github.xandergos.terraindiffusionmc.world.WorldScaleManager.getCurrentScale();
        double cellKm = C * ExplorerRaster.M_PER_NATIVE / 1000;
        int[] comp = new int[nx * ny];
        java.util.Arrays.fill(comp, -1);
        int[] stack = new int[nx * ny];
        List<WorldLake> out = new ArrayList<>();
        int id = 0;
        for (int s = 0; s < nx * ny; s++) {
            if ((fl[s] & LAKE) == 0 || (fl[s] & SEA) != 0 || comp[s] >= 0) continue;
            List<Integer> mem = new ArrayList<>();
            int sp = 0;
            stack[sp++] = s;
            comp[s] = id;
            boolean edge = false;
            while (sp > 0) {
                int c = stack[--sp];
                mem.add(c);
                int r = c / nx, q = c % nx;
                if (r == 0 || q == 0 || r == ny - 1 || q == nx - 1) edge = true;
                for (int dr = -1; dr <= 1; dr++)
                    for (int dq = -1; dq <= 1; dq++) {
                        int rr = r + dr, qq = q + dq;
                        if (rr < 0 || qq < 0 || rr >= ny || qq >= nx) continue;
                        int o = rr * nx + qq;
                        if ((fl[o] & LAKE) != 0 && (fl[o] & SEA) == 0 && comp[o] < 0) { comp[o] = id; stack[sp++] = o; }
                    }
            }
            id++;
            if (mem.size() < 2) continue;
            double area = 0;
            int low = mem.get(0);
            List<Integer> shore = new ArrayList<>();
            for (int c : mem) {
                double lat = planet ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.latitudeDeg((ci0 + c / nx + 0.5) * C * sc) : 0;
                area += cellKm * cellKm * (planet ? com.github.xandergos.terraindiffusionmc.world.WorldPlanet.areaWeight(lat) : 1);
                if (p5[c] < p5[low]) low = c;
                int r = c / nx, q = c % nx;
                boolean sh = false;
                for (int dr = -1; dr <= 1 && !sh; dr++)
                    for (int dq = -1; dq <= 1; dq++) {
                        int rr = r + dr, qq = q + dq;
                        if (rr < 0 || qq < 0 || rr >= ny || qq >= nx || comp[rr * nx + qq] != comp[c]) { sh = true; break; }
                    }
                if (sh) shore.add(c);
            }
            int best = mem.get(0);
            double bestD = -1;
            int st = Math.max(1, shore.size() / 300);
            for (int c : mem) {
                double m = Double.POSITIVE_INFINITY;
                for (int k = 0; k < shore.size(); k += st) {
                    int o = shore.get(k);
                    m = Math.min(m, Math.hypot(c / nx - o / nx, c % nx - o % nx));
                }
                if (m > bestD) { bestD = m; best = c; }
            }
            long bx = Math.round((cj0 + low % nx + 0.5) * C * sc), bz = Math.round((ci0 + low / nx + 0.5) * C * sc);
            if (planet) {
                double[] cn = com.github.xandergos.terraindiffusionmc.world.WorldPlanet.canonical(bx, bz);
                bx = Math.round(cn[0]);
                bz = Math.round(cn[1]);
            }
            if (edge && mem.size() < 4) continue;   // a sliver of a lake mostly outside the box
            out.add(new WorldLake("lake:" + bx + ":" + bz, ci0 + best / nx + 0.5, cj0 + best % nx + 0.5, area, mem.size(), lvl[low]));
            if (out.size() >= 3000) break;
        }
        out.sort((a, b) -> Double.compare(b.areaKm2(), a.areaKm2()));
        return out;
    }

    /** The world's lakes as candidates (instead of the planet grid's). */
    static void collectWorldLakes(ExplorerExport.Proj p, List<WorldLake> lakes, Map<String, String> names, float u, double kmPx, List<Cand> out) {
        double kmU = kmPx * u;
        // a map names its larger lakes only: the largest few dozen for a 2048 px square (in proportion to the picture's
        // area), of three cells (about 180 km2) or more; a renamed lake always competes
        int cap = (int) Math.max(12, Math.round(30.0 * p.w * p.h / (2048.0 * 2048.0))), n = 0;
        for (WorldLake l : lakes) {   // largest first
            double px = Math.sqrt(l.areaKm2()) / kmU;
            boolean named = names.containsKey(l.fid());
            if (!named && (px < 3 || l.cells() < 3 || n >= cap)) continue;
            if (!named) n++;
            double[] q;
            if (p.geo) {
                double[] g = ExplorerRaster.geoOfNative(l.i() * ExplorerRaster.CELL, l.j() * ExplorerRaster.CELL);
                q = p.fwd(g[0], g[1]);
            } else q = p.fwd(l.i() * ExplorerRaster.CELL, l.j() * ExplorerRaster.CELL);
            if (q == null || q[0] < 0 || q[1] < 0 || q[0] > p.w || q[1] > p.h) continue;
            Cand c = new Cand();
            c.category = "lakes";
            String gen = "Lake " + ExplorerFeatures.baseName(l.fid());
            c.text = names.getOrDefault(l.fid(), gen);
            c.italic = true;
            c.size = u * clamp(9 + px / 40, 9.5, 12);
            c.style = Style.LAKE;
            c.icon = Icon.LAKE;
            c.iconR = u * clamp(3.5 + px / 12, 4, 7);
            c.x = (float) q[0]; c.y = (float) q[1]; c.anchor = 2;
            c.prio = px >= 18 ? 760 + Math.log10(l.areaKm2()) : 500 + 10 * Math.log10(l.areaKm2());
            out.add(c);
        }
    }

    // =========================================================================
    // Legend
    // =========================================================================

    private static String hex(int argb) {
        return String.format(Locale.ROOT, "#%06x", argb & 0xffffff);
    }

    private static String op(int argb) {
        return String.format(Locale.ROOT, "%.2f", ((argb >>> 24) & 255) / 255.0);
    }

    /** The symbols and type styles of the categories on, as an SVG legend in the theme's colours. */
    static String legendSvg(Set<String> cats, Theme th) {
        List<String[]> rows = new ArrayList<>();   // icon, style, sample, description
        if (cats.contains("peaks")) {
            rows.add(new String[]{"PEAK", "PEAK", "Peak", "summit (by prominence) and its height"});
            rows.add(new String[]{"TOP", "PEAK", "Peak", "the highest summit of a continent"});
        }
        if (cats.contains("volcanoes")) rows.add(new String[]{"VOLCANO", "VOLCANO", "Mount", "volcano, and its height"});
        if (cats.contains("ranges")) rows.add(new String[]{"NONE", "RANGE", "R A N G E", "mountain range, along its axis"});
        if (cats.contains("oceans")) rows.add(new String[]{"NONE", "OCEAN", "O C E A N", "ocean; seas in italic"});
        if (cats.contains("gulfs")) rows.add(new String[]{"NONE", "SEA", "Gulf of …", "gulf or bay"});
        if (cats.contains("lakes")) rows.add(new String[]{"LAKE", "LAKE", "Lake", "lake"});
        if (cats.contains("rivers")) rows.add(new String[]{"NONE", "RIVER", "River", "river, named along its course"});
        if (cats.contains("landmasses")) rows.add(new String[]{"NONE", "CONTINENT", "CONTINENT", "continent; islands in plain type"});
        int rh = 26, w = 380, h = 34 + rows.size() * rh;
        StringBuilder s = new StringBuilder();
        s.append(String.format(Locale.ROOT, "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"%d\" height=\"%d\" font-family=\"sans-serif\">", w, h));
        s.append(String.format(Locale.ROOT, "<rect width=\"%d\" height=\"%d\" fill=\"%s\"/>", w, h, th.dark ? "#2b3a4a" : "#f7f4ee"));
        s.append(String.format(Locale.ROOT, "<text x=\"10\" y=\"20\" font-size=\"13\" font-weight=\"bold\" fill=\"%s\">Names and symbols</text>", th.dark ? "#ffffff" : "#222222"));
        int y = 34;
        for (String[] r : rows) {
            Style st = Style.valueOf(r[1]);
            int cy = y + rh / 2;
            switch (r[0]) {
                case "PEAK", "TOP" -> s.append(String.format(Locale.ROOT, "<path d=\"M22 %d L28 %d L16 %d Z\" fill=\"%s\" stroke=\"#ffffff\" stroke-width=\"1.2\"/>%s",
                        cy - 6, cy + 5, cy + 5, r[0].equals("TOP") ? "#5b3a1c" : th.dark ? "#7a4a22" : "#5b3a1c",
                        r[0].equals("TOP") ? String.format(Locale.ROOT, "<circle cx=\"22\" cy=\"%d\" r=\"1.8\" fill=\"#f3c14b\"/>", cy + 1) : ""));
                case "VOLCANO" -> s.append(String.format(Locale.ROOT, "<path d=\"M16 %d L28 %d L24.3 %d L23 %d L22 %d L21 %d L19.7 %d Z\" fill=\"#c0392b\" stroke=\"#ffffff\" stroke-width=\"1.2\"/>",
                        cy + 5, cy + 5, cy - 5, cy - 5, cy - 2, cy - 5, cy - 5));
                case "LAKE" -> s.append(String.format(Locale.ROOT, "<ellipse cx=\"22\" cy=\"%d\" rx=\"6\" ry=\"3.8\" fill=\"#4f9ae8\" stroke=\"#ffffff\" stroke-width=\"1.2\"/>", cy));
                default -> { }
            }
            boolean it = st == Style.OCEAN || st == Style.SEA || st == Style.LAKE || st == Style.RIVER;
            s.append(String.format(Locale.ROOT, "<text x=\"38\" y=\"%d\" font-size=\"12\" fill=\"%s\" stroke=\"%s\" stroke-opacity=\"%s\" stroke-width=\"3\" paint-order=\"stroke\"%s%s>%s</text>",
                    cy + 4, hex(th.fill(st)), hex(th.halo(st)), op(th.halo(st)), it ? " font-style=\"italic\"" : "",
                    st == Style.CONTINENT ? " font-weight=\"bold\"" : "", r[2]));
            s.append(String.format(Locale.ROOT, "<text x=\"140\" y=\"%d\" font-size=\"11\" fill=\"%s\">%s</text>", cy + 4, th.dark ? "#dde6ee" : "#444444", r[3]));
            y += rh;
        }
        s.append("</svg>");
        return s.toString();
    }
}
