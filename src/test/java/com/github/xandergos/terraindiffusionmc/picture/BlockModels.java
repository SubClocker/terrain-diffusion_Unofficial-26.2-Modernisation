package com.github.xandergos.terraindiffusionmc.picture;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

/**
 * Block models and textures read straight from the client jar (and the mod's own resources), turned into textured
 * quads for {@link BlockPicture}: block state files with variants and multiparts, model parents, element and state
 * rotations, uv locking, tints. The few blocks the game draws without a block model (chests, bells, decorated pots,
 * banners, water) get simple boxes here.
 */
final class BlockModels {
    static final int TINT_NONE = 0, TINT_GRASS = 1, TINT_FOLIAGE = 2, TINT_WATER = 3, TINT_DRY = 4, TINT_FIXED = 5;

    /** One texture (first frame of an animation) with its mip chain, linear light colours. */
    static final class Tex {
        final int w, h;
        /** Per level: r, g, b (linear 0..1), a. */
        final float[][] mip;
        final int[] mw, mh;
        final boolean opaque;
        float ar, ag, ab;

        Tex(int w, int h, int[] argb) {
            this.w = w;
            this.h = h;
            int levels = 1 + Math.max(0, 31 - Integer.numberOfLeadingZeros(Math.min(w, h)));
            mip = new float[levels][];
            mw = new int[levels];
            mh = new int[levels];
            float[] a = new float[w * h * 4];
            boolean op = true;
            for (int i = 0; i < w * h; i++) {
                int c = argb[i];
                a[4 * i] = LIN[(c >> 16) & 255];
                a[4 * i + 1] = LIN[(c >> 8) & 255];
                a[4 * i + 2] = LIN[c & 255];
                a[4 * i + 3] = (c >>> 24) / 255f;
                if ((c >>> 24) < 250) op = false;
            }
            opaque = op;
            mip[0] = a;
            mw[0] = w;
            mh[0] = h;
            for (int l = 1; l < levels; l++) {
                int pw = mw[l - 1], ph = mh[l - 1], nw = Math.max(1, pw / 2), nh = Math.max(1, ph / 2);
                float[] p = mip[l - 1], q = new float[nw * nh * 4];
                for (int y = 0; y < nh; y++)
                    for (int x = 0; x < nw; x++) {
                        float r = 0, g = 0, b = 0, s = 0, n = 0;
                        for (int dy = 0; dy < 2; dy++)
                            for (int dx = 0; dx < 2; dx++) {
                                int k = 4 * (Math.min(ph - 1, 2 * y + dy) * pw + Math.min(pw - 1, 2 * x + dx));
                                float al = p[k + 3];
                                r += p[k] * al; g += p[k + 1] * al; b += p[k + 2] * al; s += al; n++;
                            }
                        int k = 4 * (y * nw + x);
                        if (s > 0) { q[k] = r / s; q[k + 1] = g / s; q[k + 2] = b / s; }
                        q[k + 3] = s / n;
                    }
                mip[l] = q;
                mw[l] = nw;
                mh[l] = nh;
            }
            float r = 0, g = 0, b = 0, s = 1e-6f;
            for (int i = 0; i < w * h; i++) {
                float al = a[4 * i + 3];
                r += a[4 * i] * al; g += a[4 * i + 1] * al; b += a[4 * i + 2] * al; s += al;
            }
            ar = r / s; ag = g / s; ab = b / s;
        }
    }

    static final float[] LIN = new float[256];

    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            LIN[i] = (float) (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
    }

    /** A textured parallelogram: corner p, edges to the neighbours, unit normal; uv linear over it. */
    static final class Quad {
        double px, py, pz, nx, ny, nz;
        /** Reciprocal edge vectors: a = (h - p) . A, b = (h - p) . B, both in 0..1 inside. */
        double ax, ay, az, bx, by, bz;
        float u0, v0, ua, va, ub, vb;
        Tex tex;
        int tint, fixed;
        boolean shade = true;
        int glow;
        Direction cull;
        double[][] c = new double[4][];

        boolean finish() {
            double[] p = c[0], q = c[3], r = c[1];
            double ex = q[0] - p[0], ey = q[1] - p[1], ez = q[2] - p[2], fx = r[0] - p[0], fy = r[1] - p[1], fz = r[2] - p[2];
            double mx = fy * ez - fz * ey, my = fz * ex - fx * ez, mz = fx * ey - fy * ex, l = Math.sqrt(mx * mx + my * my + mz * mz);
            if (l < 1e-9) return false;
            nx = mx / l; ny = my / l; nz = mz / l;
            px = p[0]; py = p[1]; pz = p[2];
            double e2 = ex * ex + ey * ey + ez * ez, f2 = fx * fx + fy * fy + fz * fz;
            ax = ex / e2; ay = ey / e2; az = ez / e2;
            bx = fx / f2; by = fy / f2; bz = fz / f2;
            return true;
        }

        Quad moved(double dx, double dy, double dz) {
            Quad q = new Quad();
            q.px = px + dx; q.py = py + dy; q.pz = pz + dz;
            q.nx = nx; q.ny = ny; q.nz = nz; q.ax = ax; q.ay = ay; q.az = az; q.bx = bx; q.by = by; q.bz = bz;
            q.u0 = u0; q.v0 = v0; q.ua = ua; q.va = va; q.ub = ub; q.vb = vb;
            q.tex = tex; q.tint = tint; q.fixed = fixed; q.shade = shade; q.glow = glow;
            for (int i = 0; i < 4; i++) q.c[i] = new double[]{c[i][0] + dx, c[i][1] + dy, c[i][2] + dz};
            return q;
        }
    }

    static final class Shape {
        Quad[] quads = {};
        /** Per direction the quad of an opaque full cube (null when it is none). */
        Quad[] cube;
        int light;
        boolean fluid, glassy;
        double[] lo = {9, 9, 9}, hi = {-9, -9, -9};

        Shape of(List<Quad> q) {
            quads = q.toArray(new Quad[0]);
            Quad[] f = new Quad[6];
            boolean ok = quads.length == 6 && !fluid;
            for (Quad k : quads) {
                for (double[] p : k.c) for (int i = 0; i < 3; i++) { lo[i] = Math.min(lo[i], p[i]); hi[i] = Math.max(hi[i], p[i]); }
                if (!ok) continue;
                Direction d = Direction.getApproximateNearest(k.nx, k.ny, k.nz);
                double[] a = {9, 9, 9}, b = {-9, -9, -9};
                for (double[] p : k.c) for (int i = 0; i < 3; i++) { a[i] = Math.min(a[i], p[i]); b[i] = Math.max(b[i], p[i]); }
                int ax = d.getAxis().ordinal();
                double pl = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
                boolean face = Math.abs(a[ax] - pl) < 1e-6 && Math.abs(b[ax] - pl) < 1e-6 && k.tex.opaque;
                for (int i = 0; i < 3; i++) if (i != ax && (a[i] > 1e-6 || b[i] < 1 - 1e-6)) face = false;
                if (!face || f[d.ordinal()] != null) ok = false;
                else f[d.ordinal()] = k;
            }
            if (ok) cube = f;
            return this;
        }

        boolean occludes() {
            return cube != null;
        }
    }

    // ================================================================================================= resources

    private final List<ZipFile> jars = new ArrayList<>();
    private final List<Path> dirs = new ArrayList<>();
    private final Map<String, Tex> textures = new HashMap<>();
    private final Map<String, JsonObject> models = new HashMap<>();
    private final Map<String, JsonObject> states = new HashMap<>();
    private final Map<BlockState, Shape[]> shapes = new HashMap<>();
    final List<String> missing = new ArrayList<>();

    /** @param sources client jar(s) and resource directories, the first that has a file wins */
    BlockModels(List<Path> sources) throws IOException {
        for (Path p : sources) {
            if (Files.isDirectory(p)) dirs.add(p);
            else if (Files.exists(p)) jars.add(new ZipFile(p.toFile()));
        }
        if (jars.isEmpty()) throw new IOException("no client jar among " + sources);
    }

    private byte[] read(String path) {
        try {
            for (Path d : dirs) if (Files.exists(d.resolve(path))) return Files.readAllBytes(d.resolve(path));
            for (ZipFile z : jars) {
                var e = z.getEntry(path);
                if (e != null) try (var in = z.getInputStream(e)) { return in.readAllBytes(); }
            }
        } catch (IOException e) {
            throw new RuntimeException(path, e);
        }
        return null;
    }

    private static String path(String id, String kind, String ext) {
        int i = id.indexOf(':');
        return "assets/" + (i < 0 ? "minecraft" : id.substring(0, i)) + "/" + kind + "/" + id.substring(i + 1) + ext;
    }

    private JsonObject json(String id, String kind) {
        byte[] b = read(path(id, kind, ".json"));
        return b == null ? null : JsonParser.parseString(new String(b, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    Tex texture(String id) {
        return textures.computeIfAbsent(id.indexOf(':') < 0 ? "minecraft:" + id : id, k -> {
            byte[] b = read(path(k, "textures", ".png"));
            if (b == null) {
                missing.add("texture " + k);
                return new Tex(1, 1, new int[]{0xFFFF00FF});
            }
            try {
                BufferedImage im = ImageIO.read(new ByteArrayInputStream(b));
                int w = im.getWidth(), h = im.getHeight();
                int fh = h > w && h % w == 0 ? w : h;   // animations: the first frame
                int[] a = new int[w * fh];
                boolean gray = im.getColorModel().getNumColorComponents() == 1 && !(im.getColorModel() instanceof IndexColorModel);
                int bits = im.getColorModel().getComponentSize(0);
                for (int y = 0; y < fh; y++)
                    for (int x = 0; x < w; x++) {
                        if (gray) {   // getRGB would apply a grey gamma the game does not
                            int g = im.getRaster().getSample(x, y, 0);
                            g = bits == 16 ? g >> 8 : bits < 8 ? g * 255 / ((1 << bits) - 1) : g;
                            int al = im.getRaster().getNumBands() > 1 ? im.getRaster().getSample(x, y, 1) : 255;
                            if (bits == 16 && im.getRaster().getNumBands() > 1) al >>= 8;
                            if (im.getRaster().getNumBands() == 1) al = im.getRGB(x, y) >>> 24;
                            a[y * w + x] = al << 24 | g << 16 | g << 8 | g;
                        } else a[y * w + x] = im.getRGB(x, y);
                    }
                return new Tex(w, fh, a);
            } catch (IOException e) {
                throw new RuntimeException(k, e);
            }
        });
    }

    /** A model with its parents' textures and elements folded in. */
    private JsonObject model(String id) {
        JsonObject m = models.get(id);
        if (m != null) return m;
        JsonObject j = json(id, "models");
        if (j == null) return new JsonObject();
        if (j.has("parent")) model(j.get("parent").getAsString());
        JsonObject out = new JsonObject(), tex = new JsonObject();
        if (j.has("parent")) {
            JsonObject p = model(j.get("parent").getAsString());
            if (p.has("elements")) out.add("elements", p.get("elements"));
            if (p.has("textures")) for (var e : p.getAsJsonObject("textures").entrySet()) tex.add(e.getKey(), e.getValue());
        }
        if (j.has("textures")) for (var e : j.getAsJsonObject("textures").entrySet()) tex.add(e.getKey(), e.getValue());
        if (j.has("elements")) out.add("elements", j.get("elements"));
        out.add("textures", tex);
        models.put(id, out);
        return out;
    }

    private static String sprite(JsonObject tex, String ref) {
        for (int i = 0; i < 12 && ref != null; i++) {
            if (!ref.startsWith("#")) return ref;
            JsonElement e = tex.get(ref.substring(1));
            if (e == null) return null;
            ref = e.isJsonObject() ? e.getAsJsonObject().get("sprite").getAsString() : e.getAsString();
        }
        return ref;
    }

    // ================================================================================================= shapes

    /** The shapes a state can take (several where the game picks one by position). */
    Shape[] shapes(BlockState s) {
        Shape[] r = shapes.get(s);
        if (r == null) shapes.put(s, r = build(s));
        return r;
    }

    private Shape[] build(BlockState s) {
        Identifier id = BuiltInRegistries.BLOCK.getKey(s.getBlock());
        String name = id.getPath();
        if (s.isAir()) return new Shape[]{new Shape()};
        Shape sp = special(s, name);
        if (sp != null) { sp.light = s.getLightEmission(); return new Shape[]{sp}; }
        JsonObject st = states.computeIfAbsent(id.toString(), k -> { JsonObject j = json(k, "blockstates"); return j == null ? new JsonObject() : j; });
        List<Shape> out = new ArrayList<>();
        if (st.has("variants")) {
            for (var e : st.getAsJsonObject("variants").entrySet()) {
                if (!matches(s, e.getKey())) continue;
                for (JsonElement m : list(e.getValue())) {
                    Shape q = base(s, name);
                    List<Quad> quads = new ArrayList<>();
                    bake(m.getAsJsonObject(), name, quads, s);
                    out.add(q.of(quads));
                }
                break;
            }
        } else if (st.has("multipart")) {
            List<Quad> quads = new ArrayList<>();
            for (JsonElement p : st.getAsJsonArray("multipart")) {
                JsonObject o = p.getAsJsonObject();
                if (o.has("when") && !when(s, o.getAsJsonObject("when"))) continue;
                bake(list(o.get("apply")).get(0).getAsJsonObject(), name, quads, s);
            }
            out.add(base(s, name).of(quads));
        }
        if (out.isEmpty()) { missing.add("state " + s); out.add(new Shape()); }
        return out.toArray(new Shape[0]);
    }

    private static Shape base(BlockState s, String name) {
        Shape q = new Shape();
        q.light = s.getLightEmission();
        q.glassy = name.endsWith("glass") || name.endsWith("ice");
        return q;
    }

    private static List<JsonElement> list(JsonElement e) {
        if (e.isJsonArray()) return e.getAsJsonArray().asList();
        return List.of(e);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String value(BlockState s, String prop) {
        for (Property p : s.getProperties()) if (p.getName().equals(prop)) return p.getName(s.getValue(p));
        return null;
    }

    private static boolean matches(BlockState s, String key) {
        if (key.isEmpty()) return true;
        for (String kv : key.split(",")) {
            int i = kv.indexOf('=');
            if (i > 0 && !kv.substring(i + 1).equals(value(s, kv.substring(0, i)))) return false;
        }
        return true;
    }

    private static boolean when(BlockState s, JsonObject w) {
        for (var e : w.entrySet()) {
            if (e.getKey().equals("OR") || e.getKey().equals("AND")) {
                boolean or = e.getKey().equals("OR"), r = !or;
                for (JsonElement c : e.getValue().getAsJsonArray()) {
                    boolean b = when(s, c.getAsJsonObject());
                    r = or ? r || b : r && b;
                }
                if (!r) return false;
                continue;
            }
            String v = value(s, e.getKey()), t = e.getValue().getAsString();
            boolean neg = t.startsWith("!"), hit = false;
            for (String x : (neg ? t.substring(1) : t).split("\\|")) if (x.equals(v)) hit = true;
            if (hit == neg) return false;
        }
        return true;
    }

    /** Corners (0/1 = from/to) of each face, in the game's vertex order; index = Direction ordinal. */
    private static final int[][][] CORNERS = {
            {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}}, {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}},
            {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}}, {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}},
            {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}}, {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}};

    private static float[] defaultUv(Direction d, double[] f, double[] t) {
        double[] r = switch (d) {
            case DOWN -> new double[]{f[0], 16 - t[2], t[0], 16 - f[2]};
            case UP -> new double[]{f[0], f[2], t[0], t[2]};
            case NORTH -> new double[]{16 - t[0], 16 - t[1], 16 - f[0], 16 - f[1]};
            case SOUTH -> new double[]{f[0], 16 - t[1], t[0], 16 - f[1]};
            case WEST -> new double[]{f[2], 16 - t[1], t[2], 16 - f[1]};
            case EAST -> new double[]{16 - t[2], 16 - t[1], 16 - f[2], 16 - f[1]};
        };
        return new float[]{(float) r[0], (float) r[1], (float) r[2], (float) r[3]};
    }

    private void bake(JsonObject variant, String name, List<Quad> out, BlockState s) {
        JsonObject m = model(variant.get("model").getAsString());
        int rx = variant.has("x") ? variant.get("x").getAsInt() : 0, ry = variant.has("y") ? variant.get("y").getAsInt() : 0;
        int rz = variant.has("z") ? variant.get("z").getAsInt() : 0;
        boolean lock = variant.has("uvlock") && variant.get("uvlock").getAsBoolean();
        if (!m.has("elements")) return;
        JsonObject tex = m.getAsJsonObject("textures");
        for (JsonElement el : m.getAsJsonArray("elements")) {
            JsonObject e = el.getAsJsonObject();
            double[] f = vec(e.getAsJsonArray("from")), t = vec(e.getAsJsonArray("to"));
            boolean shade = !e.has("shade") || e.get("shade").getAsBoolean();
            int glow = e.has("light_emission") ? e.get("light_emission").getAsInt() : 0;
            for (var fe : e.getAsJsonObject("faces").entrySet()) {
                Direction d = Direction.byName(fe.getKey());
                JsonObject face = fe.getValue().getAsJsonObject();
                String sp = sprite(tex, face.get("texture").getAsString());
                if (sp == null) continue;
                float[] uv;
                if (face.has("uv")) {
                    double[] a = vec(face.getAsJsonArray("uv"));
                    uv = new float[]{(float) a[0], (float) a[1], (float) a[2], (float) a[3]};
                } else uv = defaultUv(d, f, t);
                int rot = face.has("rotation") ? face.get("rotation").getAsInt() / 90 : 0;
                Quad q = new Quad();
                q.shade = shade;
                q.glow = glow;
                q.tex = texture(sp);
                if (face.has("tintindex") && face.get("tintindex").getAsInt() >= 0) tint(q, name);
                float[][] c = new float[4][];
                for (int i = 0; i < 4; i++) {
                    int[] k = CORNERS[d.ordinal()][i];
                    double[] p = {k[0] == 0 ? f[0] : t[0], k[1] == 0 ? f[1] : t[1], k[2] == 0 ? f[2] : t[2]};
                    if (e.has("rotation")) turn(p, e.getAsJsonObject("rotation"));
                    for (int a = 0; a < 3; a++) p[a] = p[a] / 16 - 0.5;
                    state(p, rx, ry, rz);
                    for (int a = 0; a < 3; a++) p[a] += 0.5;
                    q.c[i] = p;
                    int j = (i + rot) & 3;
                    c[i] = new float[]{j < 2 ? uv[0] : uv[2], j == 0 || j == 3 ? uv[1] : uv[3]};
                }
                if (!q.finish()) continue;
                if (lock && (rx | ry | rz) != 0) {   // textures stay upright: project from the turned position
                    Direction nd = Direction.getApproximateNearest(q.nx, q.ny, q.nz);
                    for (int i = 0; i < 4; i++) {
                        double[] p = {q.c[i][0] * 16, q.c[i][1] * 16, q.c[i][2] * 16};
                        c[i] = switch (nd) {
                            case DOWN -> new float[]{(float) p[0], (float) (16 - p[2])};
                            case UP -> new float[]{(float) p[0], (float) p[2]};
                            case NORTH -> new float[]{(float) (16 - p[0]), (float) (16 - p[1])};
                            case SOUTH -> new float[]{(float) p[0], (float) (16 - p[1])};
                            case WEST -> new float[]{(float) p[2], (float) (16 - p[1])};
                            case EAST -> new float[]{(float) (16 - p[2]), (float) (16 - p[1])};
                        };
                    }
                }
                uv(q, c[0], c[3], c[1]);
                out.add(q);
            }
        }
    }

    private static void uv(Quad q, float[] o, float[] a, float[] b) {
        q.u0 = o[0] / 16; q.v0 = o[1] / 16;
        q.ua = (a[0] - o[0]) / 16; q.va = (a[1] - o[1]) / 16;
        q.ub = (b[0] - o[0]) / 16; q.vb = (b[1] - o[1]) / 16;
    }

    private static double[] vec(JsonArray a) {
        double[] r = new double[a.size()];
        for (int i = 0; i < r.length; i++) r[i] = a.get(i).getAsDouble();
        return r;
    }

    /** Element rotation about its origin (16ths of a block). */
    private static void turn(double[] p, JsonObject r) {
        double[] o = vec(r.getAsJsonArray("origin"));
        if (r.has("axis")) {
            double a = Math.toRadians(r.get("angle").getAsDouble()), sc = r.has("rescale") && r.get("rescale").getAsBoolean() ? 1 / Math.cos(a) : 1;
            rotate(p, o, "xyz".indexOf(r.get("axis").getAsString()), a, sc);
        } else for (int i = 0; i < 3; i++) {
            String k = "xyz".substring(i, i + 1);
            if (r.has(k)) rotate(p, o, i, Math.toRadians(r.get(k).getAsDouble()), 1);
        }
    }

    private static void rotate(double[] p, double[] o, int axis, double a, double sc) {
        int i = (axis + 1) % 3, j = (axis + 2) % 3;
        double u = p[i] - o[i], v = p[j] - o[j], c = Math.cos(a), s = Math.sin(a);
        p[i] = o[i] + (u * c - v * s) * sc;
        p[j] = o[j] + (u * s + v * c) * sc;
    }

    /** Rotation of a block state (clockwise seen from the positive axis, x first). */
    private static void state(double[] p, int rx, int ry, int rz) {
        for (int i = 0; i < rx / 90; i++) { double y = p[1]; p[1] = p[2]; p[2] = -y; }
        for (int i = 0; i < ry / 90; i++) { double x = p[0]; p[0] = -p[2]; p[2] = x; }
        for (int i = 0; i < rz / 90; i++) { double x = p[0]; p[0] = p[1]; p[1] = -x; }
    }

    private static void tint(Quad q, String n) {
        if (n.equals("stonecutter")) return;   // its saw has an index, but the game gives it no colour
        if (n.equals("spruce_leaves")) { q.tint = TINT_FIXED; q.fixed = 0x619961; }
        else if (n.equals("birch_leaves")) { q.tint = TINT_FIXED; q.fixed = 0x80A755; }
        else if (n.equals("lily_pad")) { q.tint = TINT_FIXED; q.fixed = 0x208030; }
        else if (n.contains("redstone")) { q.tint = TINT_FIXED; q.fixed = 0x4B0000; }
        else if (n.endsWith("_stem")) { q.tint = TINT_FIXED; q.fixed = 0xE0C71C; }
        else if (n.equals("leaf_litter")) q.tint = TINT_DRY;
        else if (n.contains("water")) q.tint = TINT_WATER;
        else q.tint = n.endsWith("leaves") || n.equals("vine") ? TINT_FOLIAGE : TINT_GRASS;
    }

    // ================================================================================================= blocks without a model

    private Shape special(BlockState s, String n) {
        List<Quad> q = new ArrayList<>();
        Shape r = new Shape();
        if (s.getBlock() instanceof LiquidBlock || n.equals("bubble_column") || n.contains("seagrass") || n.startsWith("kelp")) {
            boolean lava = n.equals("lava");
            r.fluid = true;
            Tex t = texture(lava ? "block/lava_still" : "block/water_still");
            box(q, new double[]{0, 0, 0}, new double[]{16, 14.2, 16}, d -> new Object[]{t, null}, lava ? TINT_NONE : TINT_WATER);
            for (Quad k : q) { k.cull = Direction.getApproximateNearest(k.nx, k.ny, k.nz); if (lava) k.glow = 15; }
            return r.of(q);
        }
        int turn = s.hasProperty(BlockStateProperties.HORIZONTAL_FACING) ? (int) s.getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot() / 90 : 0;
        if (n.endsWith("chest")) {
            Tex t = texture(n.equals("ender_chest") ? "entity/chest/ender" : n.contains("copper") ? "entity/chest/copper" : n.startsWith("trapped") ? "entity/chest/trapped" : "entity/chest/normal");
            entity(q, t, new double[]{1, 0, 1}, new double[]{15, 10, 15}, 0, 19, 14, 10, 14);
            entity(q, t, new double[]{1, 10, 1}, new double[]{15, 14, 15}, 0, 0, 14, 4, 14);
            entity(q, t, new double[]{7, 7, 15}, new double[]{9, 11, 16}, 0, 0, 2, 4, 1);
        } else if (n.equals("decorated_pot")) {
            Tex side = texture("entity/decorated_pot/decorated_pot_side"), clay = texture("block/terracotta");
            box(q, new double[]{1, 0, 1}, new double[]{15, 16, 15}, d -> new Object[]{d.getAxis() == Direction.Axis.Y ? clay : side, d.getAxis() == Direction.Axis.Y ? null : new float[]{1, 0, 15, 16}}, 0);
            box(q, new double[]{5, 16, 5}, new double[]{11, 17, 11}, d -> new Object[]{clay, null}, 0);
            box(q, new double[]{4, 17, 4}, new double[]{12, 20, 12}, d -> new Object[]{clay, null}, 0);
        } else if (n.endsWith("banner")) {
            Tex t = texture("block/" + n.replace("_wall", "").replace("_banner", "") + "_wool"), wood = texture("block/oak_planks");
            boolean wall = n.contains("wall");
            double z = wall ? 1 : 7.5;
            if (!wall) { turn = 0; box(q, new double[]{7.3, 0, 7.3}, new double[]{8.7, 28, 8.7}, d -> new Object[]{wood, null}, 0); }
            box(q, new double[]{1.3, wall ? -13 : 1, z}, new double[]{14.7, wall ? 13.5 : 27.5, z + 0.7}, d -> new Object[]{t, new float[]{1, 0, 15, 16}}, 0);
            box(q, new double[]{1.3, wall ? 13.5 : 27.5, z - 0.2}, new double[]{14.7, wall ? 14.8 : 28.8, z + 1}, d -> new Object[]{wood, null}, 0);
        } else if (n.equals("bell")) {
            JsonObject st = json("minecraft:bell", "blockstates");
            for (var e : st.getAsJsonObject("variants").entrySet()) if (matches(s, e.getKey())) { bake(list(e.getValue()).get(0).getAsJsonObject(), n, q, s); break; }
            Tex t = texture("entity/bell/bell_body");
            entity(q, t, new double[]{5, 6, 5}, new double[]{11, 13, 11}, 0, 0, 6, 7, 6);
            entity(q, t, new double[]{4, 4, 4}, new double[]{12, 6, 12}, 0, 13, 8, 2, 8);
            return r.of(q);
        } else return null;
        for (Quad k : q) {
            for (double[] p : k.c) {
                for (int i = 0; i < 3; i++) p[i] -= 0.5;
                state(p, 0, turn * 90, 0);
                for (int i = 0; i < 3; i++) p[i] += 0.5;
            }
            k.finish();
        }
        return r.of(q);
    }

    private interface FaceTex { Object[] of(Direction d); }

    private static void box(List<Quad> out, double[] f, double[] t, FaceTex ft, int tint) {
        for (Direction d : Direction.values()) {
            Object[] o = ft.of(d);
            float[] uv = o[1] != null ? (float[]) o[1] : defaultUv(d, f, t);
            Quad q = new Quad();
            q.tex = (Tex) o[0];
            q.tint = tint;
            float[][] c = new float[4][];
            for (int i = 0; i < 4; i++) {
                int[] k = CORNERS[d.ordinal()][i];
                q.c[i] = new double[]{(k[0] == 0 ? f[0] : t[0]) / 16, (k[1] == 0 ? f[1] : t[1]) / 16, (k[2] == 0 ? f[2] : t[2]) / 16};
                c[i] = new float[]{i < 2 ? uv[0] : uv[2], i == 0 || i == 3 ? uv[1] : uv[3]};
            }
            q.finish();
            uv(q, c[0], c[3], c[1]);
            out.add(q);
        }
    }

    /** A box with the unfolded texture layout of entity models (texel offset u, v; size dx, dy, dz). */
    private static void entity(List<Quad> out, Tex t, double[] f, double[] to, int u, int v, int dx, int dy, int dz) {
        box(out, f, to, d -> {
            float[] r = switch (d) {
                case UP -> new float[]{u + dz + dx, v, u + dz + 2 * dx, v + dz};
                case DOWN -> new float[]{u + dz, v, u + dz + dx, v + dz};
                case WEST -> new float[]{u, v + dz, u + dz, v + dz + dy};
                case SOUTH -> new float[]{u + 2 * dz + dx, v + dz, u + 2 * dz + 2 * dx, v + dz + dy};
                case EAST -> new float[]{u + dz + dx, v + dz, u + 2 * dz + dx, v + dz + dy};
                case NORTH -> new float[]{u + dz, v + dz, u + dz + dx, v + dz + dy};
            };
            for (int i = 0; i < 4; i++) r[i] *= 16f / (i % 2 == 0 ? t.w : t.h);
            return new Object[]{t, r};
        }, 0);
    }
}
