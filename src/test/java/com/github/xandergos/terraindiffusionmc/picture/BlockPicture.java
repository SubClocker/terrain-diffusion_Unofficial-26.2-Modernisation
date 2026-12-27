package com.github.xandergos.terraindiffusionmc.picture;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Pictures of a block volume as a player would see it, without starting the game: the game's own block models and
 * textures, sun with shadows, sky light with ambient occlusion, lamp light, free cameras at eye height, views from
 * above and cut-open floor plans. A small ray tracer on the processor; a 1000 x 600 picture takes a few seconds and
 * the whole tool about 400 MB.
 *
 * <pre>
 *   net.minecraft.SharedConstants.tryDetectVersion(); net.minecraft.server.Bootstrap.bootStrap();
 *   BlockPicture p = new BlockPicture((x, y, z) -> world.get(x, y, z), x0, y0, z0, x1, y1, z1);   // bounds inclusive
 *   p.tint(0x79C05A, 0x59AE30, 0x3F76E4);          // grass, leaves, water (biome colours)
 *   p.sun(150, 42);                                 // compass bearing the light comes from, height above the horizon
 *   p.plane(63, Blocks.GRASS_BLOCK.defaultBlockState());   // endless ground beyond the bounds, its top at y = 64
 *   p.save(p.eye(x, y, z, yaw, pitch, 70, 1000, 600), "front.png");   // yaw and pitch as F3 shows them; y = the eye
 *   p.save(p.lookAt(x, y, z, tx, ty, tz, 60, 1000, 600), "corner.png");
 *   p.save(p.above(x0, z0, x1, z1, 16), "plan.png");       // 16 pixels a block, north up
 *   p.cut(66); p.save(p.above(...), "floor.png"); p.cut(9999);   // everything from y = 66 up taken away
 * </pre>
 *
 * <p>Command line for a dumped volume ({@code x y z minecraft:oak_stairs[facing=north,half=bottom]} per line):
 * {@code BlockPicture dump.txt out.png eye x y z yaw pitch fov w h}, or {@code ... above pixelsPerBlock}, or
 * {@code ... look x y z tx ty tz fov w h}; several cameras may follow each other, {@code out.png} gets a number.
 *
 * <p>The client jar is found in the Gradle cache, or given with {@code -Dpicture.jar=}; the mod's own assets come from
 * {@code src/main/resources} ({@code -Dpicture.resources=}).
 */
public final class BlockPicture {
    /** The world to draw. */
    public interface World {
        BlockState get(int x, int y, int z);
    }

    private static BlockModels models;

    private final int x0, y0, z0, nx, ny, nz;
    private final short[] cell;
    private final byte[] sky, lamp;
    private final List<BlockState> states = new ArrayList<>();
    private BlockModels.Shape[][] shapes = new BlockModels.Shape[64][];
    private int cutY = Integer.MAX_VALUE;
    private int topY;
    private double sx, sy, sz;
    private final float[][] tints = new float[5][];
    private int planeY = Integer.MIN_VALUE;
    private BlockModels.Shape planeShape;
    /** Samples per pixel edge, and rays for the sky light of each sample. */
    public int samples = 2, skyRays = 4;
    public float exposure = 1.0f;
    /** A clear night with a moon: day light is taken down to {@value #MOON} of itself, lamps stay as they are. */
    public boolean night;
    private static final float MOON = 0.03f;

    // ================================================================================================= volume

    public BlockPicture(World w, int x0, int y0, int z0, int x1, int y1, int z1) {
        if (models == null) models = open();
        this.x0 = x0; this.y0 = y0; this.z0 = z0;
        nx = x1 - x0 + 1; ny = y1 - y0 + 1; nz = z1 - z0 + 1;
        cell = new short[nx * ny * nz];
        Map<BlockState, Short> ids = new IdentityHashMap<>();
        add(ids, Blocks.AIR.defaultBlockState());
        List<int[]> large = new ArrayList<>();
        for (int y = 0; y < ny; y++)
            for (int z = 0; z < nz; z++)
                for (int x = 0; x < nx; x++) {
                    BlockState s = w.get(x + x0, y + y0, z + z0);
                    if (s == null || s.isAir()) continue;
                    Short k = ids.get(s);
                    if (k == null) k = add(ids, s);
                    cell[i(x, y, z)] = k;
                    topY = Math.max(topY, y);
                    BlockModels.Shape sh = shapes[k][0];
                    if (sh.quads.length > 0 && (sh.lo[1] < -0.3 || sh.hi[1] > 1.3 || sh.lo[0] < -0.3 || sh.hi[0] > 1.3 || sh.lo[2] < -0.3 || sh.hi[2] > 1.3)) large.add(new int[]{x, y, z, k});
                }
        for (int[] l : large) spill(l);   // banners and the like reach into the cells beside them
        sky = new byte[cell.length];
        lamp = new byte[cell.length];
        light();
        tint(0x79C05A, 0x59AE30, 0x3F76E4);
        sun(145, 44);
    }

    private static BlockModels open() {
        List<Path> src = new ArrayList<>();
        String jar = System.getProperty("picture.jar"), res = System.getProperty("picture.resources", "src/main/resources");
        if (Files.isDirectory(Path.of(res))) src.add(Path.of(res));
        if (jar != null) src.add(Path.of(jar));
        else {
            Path loom = Path.of(System.getProperty("user.home"), ".gradle", "caches", "fabric-loom");
            File[] v = loom.toFile().listFiles(File::isDirectory);
            if (v != null) {
                Arrays.sort(v, (a, b) -> b.getName().compareTo(a.getName()));
                for (File f : v) if (new File(f, "minecraft-client.jar").exists()) src.add(f.toPath().resolve("minecraft-client.jar"));
            }
        }
        try {
            return new BlockModels(src);
        } catch (IOException e) {
            throw new RuntimeException("client jar not found: give it with -Dpicture.jar=", e);
        }
    }

    /** Textures or states the tool could not find (empty when all is well). */
    /** How far one sees: a larger number is clearer air. */
    public static double haze = 900;

    public static List<String> missing() {
        return models == null ? List.of() : models.missing;
    }

    private short add(Map<BlockState, Short> ids, BlockState s) {
        short k = (short) states.size();
        states.add(s);
        if (ids != null) ids.put(s, k);
        if (k >= shapes.length) shapes = Arrays.copyOf(shapes, shapes.length * 2);
        shapes[k] = models.shapes(s);
        return k;
    }

    private void spill(int[] l) {
        BlockModels.Shape s = shapes[l[3]][0];
        for (int dy = (int) Math.floor(s.lo[1]); dy < Math.ceil(s.hi[1]); dy++)
            for (int dz = (int) Math.floor(s.lo[2]); dz < Math.ceil(s.hi[2]); dz++)
                for (int dx = (int) Math.floor(s.lo[0]); dx < Math.ceil(s.hi[0]); dx++) {
                    int x = l[0] + dx, y = l[1] + dy, z = l[2] + dz;
                    if ((dx | dy | dz) == 0 || x < 0 || y < 0 || z < 0 || x >= nx || y >= ny || z >= nz || cell[i(x, y, z)] != 0) continue;
                    List<BlockModels.Quad> q = new ArrayList<>();
                    for (BlockModels.Quad k : s.quads) q.add(k.moved(-dx, -dy, -dz));
                    short id = add(null, states.get(l[3]));
                    shapes[id] = new BlockModels.Shape[]{new BlockModels.Shape().of(q)};
                    cell[i(x, y, z)] = id;
                    topY = Math.max(topY, y);
                }
    }

    private int i(int x, int y, int z) {
        return (y * nz + z) * nx + x;
    }

    /** Sky and lamp light by flooding, as the game does it. */
    private void light() {
        int n = cell.length, plane = nx * nz;
        boolean[] solid = new boolean[states.size()];
        int[] dim = new int[states.size()];
        for (int k = 0; k < solid.length; k++) {
            solid[k] = shapes[k][0].occludes();
            String nm = BuiltInRegistries.BLOCK.getKey(states.get(k).getBlock()).getPath();
            dim[k] = nm.endsWith("leaves") || shapes[k][0].fluid ? 1 : 0;
        }
        int[] queue = new int[n + 1];
        for (int pass = 0; pass < 2; pass++) {
            byte[] l = pass == 0 ? sky : lamp;
            int head = 0, tail = 0;
            if (pass == 0) {
                for (int c = 0; c < plane; c++) {
                    int v = 15;
                    for (int y = ny - 1; y >= 0 && v > 0; y--) {
                        int k = y * plane + c;
                        if (solid[cell[k]]) break;
                        v -= dim[cell[k]];
                        l[k] = (byte) Math.max(0, v);
                    }
                }
                for (int k = 0; k < n; k++) if (l[k] > 1) queue[tail++] = k;
            } else for (int k = 0; k < n; k++) {
                int e = cell[k] == 0 ? 0 : shapes[cell[k]][0].light;
                if (e > 0) { l[k] = (byte) e; queue[tail++] = k; }
            }
            // a ring buffer is enough: every cell enters again only when it grew
            int size = tail;
            while (size > 0) {
                int k = queue[head];
                head = (head + 1) % queue.length;
                size--;
                int v = l[k];
                if (v <= 1) continue;
                int x = k % nx, z = k / nx % nz, y = k / plane;
                for (int d = 0; d < 6; d++) {
                    int a = switch (d) {
                        case 0 -> x > 0 ? k - 1 : -1;
                        case 1 -> x < nx - 1 ? k + 1 : -1;
                        case 2 -> z > 0 ? k - nx : -1;
                        case 3 -> z < nz - 1 ? k + nx : -1;
                        case 4 -> y > 0 ? k - plane : -1;
                        default -> y < ny - 1 ? k + plane : -1;
                    };
                    if (a < 0 || solid[cell[a]]) continue;
                    int nv = v - 1 - dim[cell[a]];
                    if (nv > l[a]) {
                        l[a] = (byte) nv;
                        if (size < queue.length - 1) { queue[(head + size) % queue.length] = a; size++; }
                    }
                }
            }
        }
    }

    // ================================================================================================= settings

    /** Biome colours (0xRRGGBB) of grass, leaves and water. */
    public BlockPicture tint(int grass, int leaves, int water) {
        tints[BlockModels.TINT_GRASS] = rgb(grass);
        tints[BlockModels.TINT_FOLIAGE] = rgb(leaves);
        tints[BlockModels.TINT_WATER] = rgb(water);
        tints[BlockModels.TINT_DRY] = rgb(0xA37546);
        return this;
    }

    private static float[] rgb(int c) {
        return new float[]{BlockModels.LIN[(c >> 16) & 255], BlockModels.LIN[(c >> 8) & 255], BlockModels.LIN[c & 255]};
    }

    /** Where the sun stands: compass bearing (0 = north, 90 = east) and height above the horizon, degrees. */
    public BlockPicture sun(double bearing, double height) {
        double b = Math.toRadians(bearing), h = Math.toRadians(height);
        sx = Math.sin(b) * Math.cos(h);
        sz = -Math.cos(b) * Math.cos(h);
        sy = Math.sin(h);
        return this;
    }

    /** Endless ground outside the volume: its top face lies at {@code y + 1}. */
    public BlockPicture plane(int y, BlockState top) {
        planeY = y + 1;
        planeShape = models.shapes(top)[0];
        return this;
    }

    /** Leaves out every block from this height up (floor plans, cut-open houses). */
    public BlockPicture cut(int y) {
        cutY = y;
        return this;
    }

    // ================================================================================================= cameras

    /** The view of a player whose eye is at (x, y, z); yaw and pitch as the F3 screen shows them. */
    public BufferedImage eye(double x, double y, double z, double yaw, double pitch, double fov, int w, int h) {
        double a = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return view(x, y, z, -Math.sin(a) * Math.cos(p), -Math.sin(p), Math.cos(a) * Math.cos(p), fov, w, h);
    }

    /** From (x, y, z) towards (tx, ty, tz); {@code fov} is the vertical field of view in degrees. */
    public BufferedImage lookAt(double x, double y, double z, double tx, double ty, double tz, double fov, int w, int h) {
        return view(x, y, z, tx - x, ty - y, tz - z, fov, w, h);
    }

    private BufferedImage view(double ox, double oy, double oz, double fx, double fy, double fz, double fov, int w, int h) {
        double l = Math.sqrt(fx * fx + fy * fy + fz * fz);
        final double f0 = fx / l, f1 = fy / l, f2 = fz / l;
        double hx = -f2, hz = f0, hl = Math.hypot(hx, hz);
        if (hl < 1e-6) { hx = 1; hz = 0; hl = 1; }
        final double r0 = hx / hl, r2 = hz / hl;
        final double u0 = -r2 * f1, u1 = r2 * f0 - r0 * f2, u2 = r0 * f1;
        final double t = Math.tan(Math.toRadians(fov) / 2), px = 2 * t / h;
        return render(w, h, (i, j, ray) -> {
            double a = (i - w / 2.0) * px, b = (h / 2.0 - j) * px;
            double dx = f0 + a * r0 + b * u0, dy = f1 + b * u1, dz = f2 + a * r2 + b * u2, m = Math.sqrt(dx * dx + dy * dy + dz * dz);
            ray[0] = ox; ray[1] = oy; ray[2] = oz; ray[3] = dx / m; ray[4] = dy / m; ray[5] = dz / m;
            ray[6] = px / samples;
            ray[7] = 0;
        });
    }

    /** Straight down on the rectangle (inclusive), north up, {@code scale} pixels a block. */
    public BufferedImage above(int ax, int az, int bx, int bz, int scale) {
        return render((bx - ax + 1) * scale, (bz - az + 1) * scale, (i, j, ray) -> {
            ray[0] = ax + i / scale; ray[1] = y0 + Math.min(ny, cutY - (double) y0) + 1; ray[2] = az + j / scale;
            ray[3] = 1e-7; ray[4] = -1; ray[5] = 1e-7; ray[6] = 0; ray[7] = 1.0 / scale / samples;
        });
    }

    /** A view from outside with parallel lines, from the compass bearing {@code from}, {@code down} degrees below level. */
    public BufferedImage parallel(double from, double down, double cx, double cy, double cz, double scale, int w, int h) {
        double b = Math.toRadians(from), p = Math.toRadians(down);
        final double f0 = -Math.sin(b) * Math.cos(p), f1 = -Math.sin(p), f2 = Math.cos(b) * Math.cos(p);
        double hl = Math.hypot(f0, f2);
        final double r0 = -f2 / hl, r2 = f0 / hl, u0 = -r2 * f1, u1 = r2 * f0 - r0 * f2, u2 = r0 * f1;
        double far = nx + ny + nz;
        return render(w, h, (i, j, ray) -> {
            double a = (i - w / 2.0) / scale, c = (h / 2.0 - j) / scale;
            ray[0] = cx + a * r0 + c * u0 - far * f0; ray[1] = cy + c * u1 - far * f1; ray[2] = cz + a * r2 + c * u2 - far * f2;
            ray[3] = f0; ray[4] = f1; ray[5] = f2; ray[6] = 0; ray[7] = 1.0 / scale / samples;
        });
    }

    private interface Camera { void ray(double i, double j, double[] ray); }

    private BufferedImage render(int w, int h, Camera cam) {
        int[] out = new int[w * h];
        IntStream.range(0, h).parallel().forEach(j -> {
            double[] ray = new double[8];
            float[] c = new float[3], s = new float[3];
            Hit[] hits = {new Hit(), new Hit()};
            for (int i = 0; i < w; i++) {
                s[0] = s[1] = s[2] = 0;
                for (int a = 0; a < samples; a++)
                    for (int b = 0; b < samples; b++) {
                        cam.ray(i + (a + 0.5) / samples, j + (b + 0.5) / samples, ray);
                        shade(ray, c, hits, (i * 73856093) ^ (j * 19349663) ^ (a * 2 + b) * 83492791);
                        for (int k = 0; k < 3; k++) s[k] += tone(c[k]);
                    }
                int r = 255 << 24;
                for (int k = 0; k < 3; k++) r |= Math.max(0, Math.min(255, Math.round(255 * s[k] / (samples * samples)))) << (16 - 8 * k);
                out[j * w + i] = r;
            }
        });
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        im.setRGB(0, 0, w, h, out, 0, w);
        return im;
    }

    private float tone(float c) {
        c *= exposure;
        if (c > 0.7f) c = 0.7f + 0.3f * (float) Math.tanh((c - 0.7f) / 0.3f * 0.8f);   // soft shoulder
        return c <= 0.0031308f ? 12.92f * c : (float) (1.055 * Math.pow(c, 1 / 2.4) - 0.055);
    }

    // ================================================================================================= light

    private void shade(double[] ray, float[] out, Hit[] hits, int seed) {
        double ox = ray[0], oy = ray[1], oz = ray[2], dx = ray[3], dy = ray[4], dz = ray[5];
        out[0] = out[1] = out[2] = 0;
        float left = 1;
        double t = 0;
        Hit h = hits[0];
        for (int layer = 0; layer < 6 && left > 0.02f; layer++) {
            if (!trace(ox, oy, oz, dx, dy, dz, t, 1e9, true, ray[6], ray[7], h)) {
                float[] s = skyColour(dx, dy, dz);
                for (int k = 0; k < 3; k++) out[k] += left * s[k];
                return;
            }
            t = h.t + 1e-6;
            double nxx = h.nx, nyy = h.ny, nzz = h.nz;
            double px = ox + dx * h.t, py = oy + dy * h.t, pz = oz + dz * h.t;
            double ex = px + nxx * 0.004, ey = py + nyy * 0.004, ez = pz + nzz * 0.004;
            double lx = nxx, ly = nyy, lz = nzz;
            if (!h.shade) { lx = 0; ly = 1; lz = 0; }   // plants and other flat models are lit from above, as in the game
            double nl = lx * sx + ly * sy + lz * sz;
            float sun = nl > 0 ? (float) nl * open(ex, ey, ez, hits[1]) : 0;
            // sky light: rays over the hemisphere, those that meet a block bring a little of its colour back
            float r = 0, g = 0, b = 0;
            float inner = sample(sky, ex, ey, ez, nxx, nyy, nzz) / 15f;
            float bounce = 0.10f + 0.30f * inner * inner;
            for (int k = 0; k < skyRays; k++) {
                int q = seed * 31 + k * 668265263 + layer * 7;
                q ^= q >>> 15; q *= 0x2c1b3c6d; q ^= q >>> 12; q *= 0x297a2d39; q ^= q >>> 15;
                double a = (q & 0xFFFF) / 65536.0 * Math.PI * 2, e = ((q >>> 16 & 0xFFFF) / 65536.0 + k) / skyRays, sr = Math.sqrt(e), cz = Math.sqrt(1 - e);
                double tx, ty, tz;
                if (Math.abs(ly) > 0.9) { tx = 1; ty = 0; tz = 0; } else { tx = 0; ty = 1; tz = 0; }
                double bx = ty * lz - tz * ly, by = tz * lx - tx * lz, bz = tx * ly - ty * lx, bl = Math.sqrt(bx * bx + by * by + bz * bz);
                bx /= bl; by /= bl; bz /= bl;
                double qx = by * lz - bz * ly, qy = bz * lx - bx * lz, qz = bx * ly - by * lx;
                double ca = Math.cos(a) * sr, sa = Math.sin(a) * sr;
                double wx = bx * ca + qx * sa + lx * cz, wy = by * ca + qy * sa + ly * cz, wz = bz * ca + qz * sa + lz * cz;
                if (trace(ex, ey, ez, wx, wy, wz, 0, 14, false, 0, 0, hits[1])) {
                    BlockModels.Tex x = hits[1].tex;
                    float[] tc = colour(hits[1]);
                    r += x.ar * tc[0] * bounce; g += x.ag * tc[1] * bounce; b += x.ab * tc[2] * bounce;
                } else if (wy > -0.02 || planeY == Integer.MIN_VALUE) { r += 0.40f; g += 0.47f; b += 0.58f; }
                else { r += 0.16f; g += 0.17f; b += 0.10f; }
            }
            r /= skyRays; g /= skyRays; b /= skyRays;
            float lampL = sample(lamp, ex, ey, ez, nxx, nyy, nzz) / 15f;
            float lv = (float) Math.pow(lampL, 2.2) * 0.95f + (h.glow > 0 ? 0.6f * h.glow / 15f : 0);
            float day = night ? MOON : 1, blue = night ? 1.5f * MOON : 1;
            float lr = day * (1.25f * sun + r) + lv * 1.0f, lg = day * (1.18f * sun + g) + lv * 0.74f, lb = blue * (1.02f * sun + b) + lv * 0.46f;
            float al = h.a, fog = (float) (1 - Math.exp(-Math.max(0, h.t - 40) / haze));
            float[] s = fog > 0.01f ? skyColour(dx, 0.02, dz) : null;
            float cr = h.r * lr, cg = h.g * lg, cb = h.b * lb;
            if (s != null) { cr += fog * (s[0] - cr); cg += fog * (s[1] - cg); cb += fog * (s[2] - cb); }
            out[0] += left * al * cr; out[1] += left * al * cg; out[2] += left * al * cb;
            left *= 1 - al;
        }
    }

    private float[] colour(Hit h) {
        if (h.tint == BlockModels.TINT_NONE) return WHITE;
        return h.tint == BlockModels.TINT_FIXED ? rgb(h.fixed) : tints[h.tint];
    }

    private static final float[] WHITE = {1, 1, 1};

    private float[] skyColour(double dx, double dy, double dz) {
        float u = (float) Math.max(0, Math.min(1, dy * 1.6));
        float k = (float) Math.pow(1 - u, 2.2);
        double s = Math.max(0, dx * sx + dy * sy + dz * sz);
        float g = (float) (0.10 * Math.pow(s, 12) + (s > 0.9995 ? 3 : 0));
        float m = night ? 0.018f : 1;
        return new float[]{m * (0.17f + 0.42f * k + g), m * (0.33f + 0.35f * k + g), m * (0.72f + 0.13f * k + g * 0.8f)};
    }

    /** How much of the sun reaches a point (glass and water let some through). */
    private float open(double x, double y, double z, Hit h) {
        float v = 1;
        double t = 0;
        for (int i = 0; i < 6; i++) {
            if (!trace(x, y, z, sx, sy, sz, t, 1e9, false, 0, 0, h)) return v;
            if (h.a > 0.9f) return 0;
            v *= 1 - h.a;
            t = h.t + 1e-6;
        }
        return v;
    }

    /** Flooded light at a point, smooth between the cells round it on the open side of the surface. */
    private float sample(byte[] l, double x, double y, double z, double nxx, double nyy, double nzz) {
        double px = x + nxx * 0.5 - 0.5 - x0, py = y + nyy * 0.5 - 0.5 - y0, pz = z + nzz * 0.5 - 0.5 - z0;
        int ix = (int) Math.floor(px), iy = (int) Math.floor(py), iz = (int) Math.floor(pz);
        double fx = px - ix, fy = py - iy, fz = pz - iz, s = 0, w = 0;
        for (int k = 0; k < 8; k++) {
            int cx = ix + (k & 1), cy = iy + (k >> 1 & 1), cz = iz + (k >> 2);
            double a = ((k & 1) == 0 ? 1 - fx : fx) * ((k >> 1 & 1) == 0 ? 1 - fy : fy) * ((k >> 2) == 0 ? 1 - fz : fz);
            if (a <= 1e-6) continue;
            if (cx < 0 || cy < 0 || cz < 0 || cx >= nx || cy >= ny || cz >= nz) { if (l == sky) s += a * 15; w += a; continue; }
            int c = i(cx, cy, cz);
            if (shapes[cell[c]][0].occludes()) continue;
            s += a * l[c];
            w += a;
        }
        return w < 1e-6 ? 0 : (float) (s / w);
    }

    // ================================================================================================= rays

    private static final class Hit {
        double t, nx, ny, nz;
        float r, g, b, a;
        int tint, fixed, glow;
        boolean shade;
        BlockModels.Tex tex;
    }

    /**
     * The first surface along a ray after {@code tMin}. {@code colour}: work out its colour too ({@code cone}, {@code flat}:
     * width of the ray per block of distance and at its start, for the mip level).
     */
    private boolean trace(double ox, double oy, double oz, double dx, double dy, double dz, double tMin, double tMax, boolean colour, double cone, double flat, Hit h) {
        int hy = (int) Math.min(Math.min(ny, topY + 1), Math.max(0L, (long) cutY - y0));
        double a = tMin, b = tMax;
        // clip to the volume
        double ix = 1 / dx, iy = 1 / dy, iz = 1 / dz;
        double t1 = (x0 - ox) * ix, t2 = (x0 + nx - ox) * ix;
        a = Math.max(a, Math.min(t1, t2)); b = Math.min(b, Math.max(t1, t2));
        t1 = (y0 - oy) * iy; t2 = (y0 + hy - oy) * iy;
        a = Math.max(a, Math.min(t1, t2)); b = Math.min(b, Math.max(t1, t2));
        t1 = (z0 - oz) * iz; t2 = (z0 + nz - oz) * iz;
        a = Math.max(a, Math.min(t1, t2)); b = Math.min(b, Math.max(t1, t2));
        if (a < b && walk(ox, oy, oz, dx, dy, dz, ix, iy, iz, a, b, tMin, hy, colour, cone, flat, h)) return true;
        if (planeY == Integer.MIN_VALUE || dy >= -1e-9) return false;
        double t = (planeY - oy) * iy;
        if (t <= tMin || t > tMax) return false;
        double px = ox + dx * t, pz = oz + dz * t;
        if (px >= x0 && px < x0 + nx && pz >= z0 && pz < z0 + nz && planeY > y0) return false;   // the volume has its own ground
        BlockModels.Quad q = null;
        for (BlockModels.Quad k : planeShape.quads) if (k.ny > 0.5) q = k;
        if (q == null) return false;
        h.t = t;
        fill(h, q, px - Math.floor(px), 1, pz - Math.floor(pz), colour, cone * t + flat);
        return true;
    }

    private boolean walk(double ox, double oy, double oz, double dx, double dy, double dz, double ix, double iy, double iz,
                         double a, double b, double tMin, int hy, boolean colour, double cone, double flat, Hit h) {
        double e = a + 1e-7;
        int cx = clamp((int) Math.floor(ox + dx * e - x0), nx), cy = clamp((int) Math.floor(oy + dy * e - y0), hy), cz = clamp((int) Math.floor(oz + dz * e - z0), nz);
        int stx = dx > 0 ? 1 : -1, sty = dy > 0 ? 1 : -1, stz = dz > 0 ? 1 : -1;
        double tx = dx == 0 ? 1e30 : (x0 + cx + (dx > 0 ? 1 : 0) - ox) * ix, ty = dy == 0 ? 1e30 : (y0 + cy + (dy > 0 ? 1 : 0) - oy) * iy, tz = dz == 0 ? 1e30 : (z0 + cz + (dz > 0 ? 1 : 0) - oz) * iz;
        double ddx = Math.abs(ix), ddy = Math.abs(iy), ddz = Math.abs(iz);
        // the face the ray enters through
        double t = a;
        int face = -1;
        if (a > tMin) {
            double fx = Math.min((x0 - ox) * ix, (x0 + nx - ox) * ix), fz = Math.min((z0 - oz) * iz, (z0 + nz - oz) * iz);
            face = Math.abs(fx - a) < 1e-9 ? (dx > 0 ? 4 : 5) : Math.abs(fz - a) < 1e-9 ? (dz > 0 ? 2 : 3) : (dy > 0 ? 0 : 1);
        }
        while (true) {
            int id = cell[i(cx, cy, cz)];
            if (id != 0) {
                BlockModels.Shape[] v = shapes[id];
                BlockModels.Shape s = v.length == 1 ? v[0] : v[Math.floorMod(((cx + x0) * 3129871) ^ ((cz + z0) * 116129781) ^ (cy + y0) * 7919, v.length)];
                double lx = ox - x0 - cx, ly = oy - y0 - cy, lz = oz - z0 - cz;
                if (s.cube != null) {
                    if (face >= 0 && t > tMin) {
                        h.t = t;
                        fill(h, s.cube[face], lx + dx * t, ly + dy * t, lz + dz * t, colour, cone * t + flat);
                        return true;
                    }
                } else if (quads(s, id, cx, cy, cz, lx, ly, lz, dx, dy, dz, tMin, b, colour, cone, flat, h)) return true;
            }
            if (tx < ty && tx < tz) {
                t = tx; cx += stx; tx += ddx; face = dx > 0 ? 4 : 5;
                if (cx < 0 || cx >= nx) return false;
            } else if (ty < tz) {
                t = ty; cy += sty; ty += ddy; face = dy > 0 ? 0 : 1;
                if (cy < 0 || cy >= hy) return false;
            } else {
                t = tz; cz += stz; tz += ddz; face = dz > 0 ? 2 : 3;
                if (cz < 0 || cz >= nz) return false;
            }
            if (t > b) return false;
        }
    }

    private static int clamp(int v, int n) {
        return v < 0 ? 0 : v >= n ? n - 1 : v;
    }

    private boolean quads(BlockModels.Shape s, int id, int cx, int cy, int cz, double lx, double ly, double lz, double dx, double dy, double dz,
                          double tMin, double tMax, boolean colour, double cone, double flat, Hit h) {
        double best = tMax;
        BlockModels.Quad hit = null;
        double ha = 0, hb = 0;
        for (BlockModels.Quad q : s.quads) {
            double dn = dx * q.nx + dy * q.ny + dz * q.nz;
            if (colour ? dn >= -1e-9 : Math.abs(dn) < 1e-9) continue;
            double t = ((q.px - lx) * q.nx + (q.py - ly) * q.ny + (q.pz - lz) * q.nz) / dn;
            if (t <= tMin + 1e-9 || t > best + 1e-6) continue;
            double rx = lx + dx * t - q.px, ry = ly + dy * t - q.py, rz = lz + dz * t - q.pz;
            double a = rx * q.ax + ry * q.ay + rz * q.az;
            if (a < -1e-7 || a > 1 + 1e-7) continue;
            double b = rx * q.bx + ry * q.by + rz * q.bz;
            if (b < -1e-7 || b > 1 + 1e-7) continue;
            if (s.fluid && fluid(cx + q.cull.getStepX(), cy + q.cull.getStepY(), cz + q.cull.getStepZ())) continue;
            if (s.glassy && same(id, cx + (int) Math.round(q.nx), cy + (int) Math.round(q.ny), cz + (int) Math.round(q.nz))) continue;
            if (!q.tex.opaque) {
                if (texel(q, a, b)[3] < 0.1f) continue;
            }
            best = Math.min(best, t);
            hit = q;
            ha = a;
            hb = b;
        }
        if (hit == null) return false;
        h.t = best;
        fill(h, hit, ha, hb, colour, cone * best + flat);
        if (s.fluid) h.a = hit.glow > 0 ? 1 : 0.62f;
        return true;
    }

    private boolean fluid(int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < nx && y < ny && z < nz && shapes[cell[i(x, y, z)]][0].fluid;
    }

    private boolean same(int id, int x, int y, int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < nx && y < ny && z < nz && cell[i(x, y, z)] == id;
    }

    private static final ThreadLocal<float[]> TEXEL = ThreadLocal.withInitial(() -> new float[4]);

    private static float[] texel(BlockModels.Quad q, double a, double b) {
        BlockModels.Tex t = q.tex;
        int x = clamp((int) ((q.u0 + a * q.ua + b * q.ub) * t.w), t.w), y = clamp((int) ((q.v0 + a * q.va + b * q.vb) * t.h), t.h);
        float[] r = TEXEL.get();
        System.arraycopy(t.mip[0], 4 * (y * t.w + x), r, 0, 4);
        return r;
    }

    private void fill(Hit h, BlockModels.Quad q, double x, double y, double z, boolean colour, double width) {
        double rx = x - q.px, ry = y - q.py, rz = z - q.pz;
        fill(h, q, rx * q.ax + ry * q.ay + rz * q.az, rx * q.bx + ry * q.by + rz * q.bz, colour, width);
    }

    private void fill(Hit h, BlockModels.Quad q, double a, double b, boolean colour, double width) {
        h.nx = q.nx; h.ny = q.ny; h.nz = q.nz;
        h.tint = q.tint; h.fixed = q.fixed; h.glow = q.glow; h.shade = q.shade; h.tex = q.tex;
        BlockModels.Tex t = q.tex;
        double u = q.u0 + a * q.ua + b * q.ub, v = q.v0 + a * q.va + b * q.vb;
        int x = clamp((int) (u * t.w), t.w), y = clamp((int) (v * t.h), t.h);
        h.a = t.opaque ? 1 : t.mip[0][4 * (y * t.w + x) + 3];
        if (!colour) return;
        double texels = width * 16;
        int l = 0;
        while (texels > 1.6 && l < t.mip.length - 1) { texels /= 2; l++; }
        float[] m = t.mip[l];
        int k = 4 * (Math.min(t.mh[l] - 1, y >> l) * t.mw[l] + Math.min(t.mw[l] - 1, x >> l));
        float[] c = colour(h);
        h.r = m[k] * c[0]; h.g = m[k + 1] * c[1]; h.b = m[k + 2] * c[2];
        if (h.a > 0.95f) h.a = 1;
    }

    // ================================================================================================= files

    public static void save(BufferedImage im, String file) throws IOException {
        File f = new File(file);
        if (f.getAbsoluteFile().getParentFile() != null) f.getAbsoluteFile().getParentFile().mkdirs();
        ImageIO.write(im, "png", f);
    }

    /** Pictures side by side in rows of {@code columns}, each with a line of text under it. */
    public static BufferedImage sheet(List<BufferedImage> pics, List<String> names, int columns) {
        int w = 0, h = 0, pad = 6, text = 18;
        for (BufferedImage p : pics) { w = Math.max(w, p.getWidth()); h = Math.max(h, p.getHeight()); }
        int rows = (pics.size() + columns - 1) / columns;
        BufferedImage im = new BufferedImage(columns * (w + pad) + pad, rows * (h + text + pad) + pad, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setColor(new Color(0xF4F2EC));
        g.fillRect(0, 0, im.getWidth(), im.getHeight());
        g.setColor(new Color(0x222222));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        for (int i = 0; i < pics.size(); i++) {
            int x = pad + i % columns * (w + pad), y = pad + i / columns * (h + text + pad);
            g.drawImage(pics.get(i), x, y, null);
            if (i < names.size()) g.drawString(names.get(i), x + 2, y + h + 14);
        }
        g.dispose();
        return im;
    }

    /** A block state from its text form, {@code minecraft:oak_stairs[facing=north]}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static BlockState parse(String s) {
        s = s.replace("Block{", "").replace("}", "");
        int i = s.indexOf('[');
        BlockState b = BuiltInRegistries.BLOCK.getValue(Identifier.parse(i < 0 ? s : s.substring(0, i))).defaultBlockState();
        if (i < 0) return b;
        for (String kv : s.substring(i + 1, s.length() - 1).split(",")) {
            int e = kv.indexOf('=');
            for (Property p : b.getProperties())
                if (e > 0 && p.getName().equals(kv.substring(0, e))) {
                    var v = p.getValue(kv.substring(e + 1));
                    if (v.isPresent()) b = b.setValue(p, (Comparable) v.get());
                }
        }
        return b;
    }

    public static void main(String[] a) throws IOException {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        com.github.xandergos.terraindiffusionmc.village.building.WarmthCheck.tags();
        Map<Long, BlockState> m = new HashMap<>();
        int[] lo = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, hi = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        Map<String, BlockState> known = new HashMap<>();
        for (String l : Files.readAllLines(Path.of(a[0]))) {
            String[] p = l.trim().split(" ");
            if (p.length < 4) continue;
            int[] c = {Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
            for (int i = 0; i < 3; i++) { lo[i] = Math.min(lo[i], c[i]); hi[i] = Math.max(hi[i], c[i]); }
            m.put(net.minecraft.core.BlockPos.asLong(c[0], c[1], c[2]), known.computeIfAbsent(p[3], BlockPicture::parse));
        }
        BlockPicture p = new BlockPicture((x, y, z) -> m.get(net.minecraft.core.BlockPos.asLong(x, y, z)), lo[0], lo[1], lo[2], hi[0], hi[1], hi[2]);
        int n = 0;
        for (int i = 2; i < a.length; n++) {
            String out = n == 0 ? a[1] : a[1].replace(".png", "_" + n + ".png");
            double[] v = new double[9];
            int k = a[i].equals("above") ? 1 : a[i].equals("eye") ? 8 : 9;
            for (int j = 0; j < k; j++) v[j] = Double.parseDouble(a[i + 1 + j]);
            save(switch (a[i]) {
                case "above" -> p.above(lo[0], lo[2], hi[0], hi[2], (int) v[0]);
                case "eye" -> p.eye(v[0], v[1], v[2], v[3], v[4], v[5], (int) v[6], (int) v[7]);
                default -> p.lookAt(v[0], v[1], v[2], v[3], v[4], v[5], v[6], (int) v[7], (int) v[8]);
            }, out);
            System.out.println("wrote " + out);
            i += k + 1;
        }
        if (!missing().isEmpty()) System.out.println("missing: " + missing());
        System.exit(0);
    }
}
