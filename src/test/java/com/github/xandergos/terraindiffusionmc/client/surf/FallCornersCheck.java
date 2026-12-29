package com.github.xandergos.terraindiffusionmc.client.surf;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;

import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The upper edge of a river's fall is one level line. The game lets flowing water stand the lower at a corner of its block
 * the more air there is round it; the shader pack's vertex stage brings all these corners to the lip's height
 * (td_photon_fall.glsl, td_fall_corner). Whether it catches every one of them, and nothing else, is tried here on the faces the
 * game's own {@link FluidRenderer} makes of a river with falls of all kinds: the heights once taken for granted (7/9 and 8/9 of
 * a block) were wrong, and the falls had a row of points above the lip.
 */
public class FallCornersCheck {
    private static final int N = RiverSurface.N, M = 48;   // (the part that is built: columns 8 to 8 + M)
    private static final int[] DX = {1, -1, 0, 0}, DZ = {0, 0, 1, -1};
    private static final int NONE = Integer.MIN_VALUE;

    public static void main(String[] args) throws Exception {
        String glsl = Files.readString(Path.of("src/client/resources/td_shaders/photon/td_photon_fall.glsl"));
        double lowest = constant(glsl, "TD_FALL_LOWEST"), highest = constant(glsl, "TD_FALL_HIGHEST");
        // (the rule below is the shader's)
        for (String line : new String[]{"ivec2 q = corner - ivec2(i & 1, i >> 1);", "ivec2 corner = ivec2(floor(cameraPositionFract.xz + scene.xz - uRiverBox.xy + 0.5));",
                "float above = mod(t.x + 8.0 / 9.0 - y + 512.0, 1024.0) - 512.0;", "if (above > -TD_FALL_HIGHEST && above < TD_FALL_LOWEST) lip = max(lip, y + above);"})
            if (!glsl.contains(line)) throw new IllegalStateException("td_fall_corner has changed, change this check with it: " + line);
        int bad = 0;
        for (int wet = 0; wet < 2; wet++) {
            River r = new River(7L + wet, wet > 0);
            int faults = r.faults(lowest, highest, true);
            System.out.printf(Locale.ROOT, "%s: %d corners by falls, %d faults%n", wet > 0 ? "with water over the steps of one block" : "as generated", r.seen, faults);
            bad += faults;
            // (the fault this check is for: only corners less than 0.3 blocks below the lip were moved)
            int old = r.faults(0.3, 0.3, false);
            System.out.println("  planted, corners from 0.3 below the lip on: " + old + " faults");
            if (old == 0) throw new IllegalStateException("the planted fault is not found");
            if (r.seen < 5000) throw new IllegalStateException("too few falls");
        }
        System.out.println(bad == 0 ? "corners of the falls: PASS" : "corners of the falls: " + bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static double constant(String glsl, String name) {
        Matcher m = Pattern.compile("const float " + name + " = ([0-9.]+);").matcher(glsl);
        if (!m.find()) throw new IllegalStateException("no " + name);
        return Double.parseDouble(m.group(1));
    }

    /** Levels in patches of one to six blocks, with drops of one, two and more, between banks high and low; its faces as the game makes them. */
    private static final class River {
        final int[] top = new int[N * N];   // y of the top water block
        final boolean[] high = new boolean[N * N];   // (a bank that stands over the water)
        final boolean wet;
        final RiverSurface surface;
        final java.util.ArrayList<float[]> corners = new java.util.ArrayList<>();   // x, y, z, and the y of their block
        int seen;

        River(long seed, boolean wet) throws Exception {
            this.wet = wet;
            Random random = new Random(seed);
            int[] steps = {60, 60, 61, 61, 62, 64, 67, 72, NONE};
            Arrays.fill(top, NONE);
            for (int patch = 0; patch < N * N / 5; patch++) {
                int x0 = random.nextInt(N), z0 = random.nextInt(N), w = 1 + random.nextInt(6), h = 1 + random.nextInt(6), level = steps[random.nextInt(steps.length)];
                boolean up = random.nextBoolean();
                for (int z = z0; z < Math.min(N, z0 + h); z++) for (int x = x0; x < Math.min(N, x0 + w); x++) { top[z * N + x] = level; high[z * N + x] = up; }
            }
            surface = new RiverSurface(0, 0, (x, z, f) -> {
                if (top[z * N + x] == NONE) return false;
                f.dx = 1;
                f.dz = 0;
                f.speed = 1.5f;
                f.flood = 1;
                f.level = top[z * N + x] + 1;
                f.ground = f.level - 2;
                return true;
            }, 1f, 1f, null, 72, 62);
            tesselate();
        }

        /** 0 air, 1 rock, 2 a spring, 3 flowing water beside one, 4 falling water: a curtain as RiverCurtain lays it. */
        int block(int x, int y, int z) {
            if (x < 1 || z < 1 || x >= N - 1 || z >= N - 1) return 0;
            int t = top[z * N + x];
            if (t == NONE) return y <= (high[z * N + x] ? 75 : 58) ? 1 : 0;
            if (y <= t) return y > t - 2 ? 2 : 1;
            int beside = NONE;
            for (int k = 0; k < 4; k++) beside = Math.max(beside, top[(z + DZ[k]) * N + x + DX[k]]);
            if (y > beside) return 0;
            if (beside >= t + 2) return y == beside ? 3 : 4;
            return wet ? 3 : 0;
        }

        /** The game's faces, their corners in the world's places. */
        void tesselate() throws Exception {
            SharedConstants.tryDetectVersion();
            PrintStream out = System.out;
            Bootstrap.bootStrap();
            System.setOut(out);
            Field unsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            unsafe.setAccessible(true);
            Material.Baked still = new Material.Baked((TextureAtlasSprite) ((sun.misc.Unsafe) unsafe.get(null)).allocateInstance(TextureAtlasSprite.class), false);
            FluidModel model = new FluidModel(ChunkSectionLayer.TRANSLUCENT, still, still, null, null);
            FluidRenderer renderer = new FluidRenderer(new FluidStateModelSet(Map.of(Fluids.WATER, model, Fluids.FLOWING_WATER, model), model));
            BlockState water = Blocks.WATER.defaultBlockState();
            BlockState[] states = {Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(), water, water.setValue(LiquidBlock.LEVEL, 1), water.setValue(LiquidBlock.LEVEL, 8)};
            Method tesselate = Arrays.stream(FluidRenderer.class.getMethods()).filter(m -> m.getName().equals("tesselate")).findFirst().orElseThrow();
            Class<?> level = tesselate.getParameterTypes()[0];
            Object world = Proxy.newProxyInstance(FallCornersCheck.class.getClassLoader(), new Class<?>[]{level}, (p, m, a) -> switch (m.getName()) {
                case "getBlockState" -> states[at((BlockPos) a[0])];
                case "getFluidState" -> states[at((BlockPos) a[0])].getFluidState();
                case "cardinalLighting" -> CardinalLighting.DEFAULT;
                case "getBrightness" -> 15;
                default -> m.isDefault() ? InvocationHandler.invokeDefault(p, m, a) : m.getReturnType() == int.class ? 0 : m.getReturnType() == float.class ? (Object) 1f : m.getReturnType() == boolean.class ? false : null;
            });
            int[] block = new int[3];
            Object taker = Proxy.newProxyInstance(FallCornersCheck.class.getClassLoader(), new Class<?>[]{VertexConsumer.class}, (p, m, a) -> {
                if (m.getName().equals("addVertex") && a.length >= 3 && a[0] instanceof Float x) {
                    corners.add(new float[]{x + (block[0] & ~15), (Float) a[1] + (block[1] & ~15), (Float) a[2] + (block[2] & ~15), block[1]});
                } else if (m.isDefault()) {
                    return InvocationHandler.invokeDefault(p, m, a);
                }
                return m.getReturnType() == void.class ? null : p;
            });
            FluidRenderer.Output output = l -> (VertexConsumer) taker;
            for (int y = 57; y <= 73; y++) {
                for (int z = 8; z < 8 + M; z++) {
                    for (int x = 8; x < 8 + M; x++) {
                        int b = block(x, y, z);
                        if (b < 2) continue;
                        block[0] = x;
                        block[1] = y;
                        block[2] = z;
                        tesselate.invoke(renderer, world, new BlockPos(x, y, z), output, states[b], states[b].getFluidState());
                    }
                }
            }
        }

        private int at(BlockPos p) { return block(p.getX(), p.getY(), p.getZ()); }

        /** Corners left below the lip or torn from their neighbours, and block floors that were moved. */
        int faults(double lowest, double highest, boolean tell) {
            float[] lips = surface.lips;
            Map<Long, Double> edge = new HashMap<>();
            Map<String, Integer> kinds = new TreeMap<>();
            seen = 0;
            for (float[] c : corners) {
                int cx = (int) Math.floor(c[0] + 0.5), cz = (int) Math.floor(c[2] + 0.5);
                double y = c[1], lip = -1e6;
                boolean near = false;
                for (int i = 0; i < 4; i++) {
                    int k = ((cz - (i >> 1)) * N + cx - (i & 1)) * 4;
                    if (lips[k + 3] < 0.5 || lips[k + 2] <= 0) continue;
                    double above = lips[k] + 8.0 / 9 - y;
                    above = above + 512 - 1024 * Math.floor((above + 512) / 1024) - 512;
                    if (Math.abs(above) < 1) near = true;
                    if (above > -highest && above < lowest) lip = Math.max(lip, y + above);
                }
                double to = lip < -1e5 ? y : lip, part = y - Math.floor(y + 0.002);
                if (part < 0.004) {   // (a block's floor, or water under water)
                    if (to != y) kinds.merge("a block's floor was moved", 1, Integer::sum);
                    continue;
                }
                if (!near) continue;
                seen++;
                if (Math.abs(to - Math.floor(to) - 8.0 / 9) > 0.002) kinds.merge(String.format(Locale.ROOT, "%.2f over its floor and left there", part), 1, Integer::sum);
                Double was = edge.putIfAbsent(((cx * 4096L + cz) * 4096L) + (long) c[3], to);
                if (was != null && Math.abs(was - to) > 0.002) kinds.merge("two heights at one corner", 1, Integer::sum);
            }
            if (tell) kinds.forEach((k, n) -> System.out.println("  FAIL " + n + " times: " + k));
            return kinds.values().stream().mapToInt(Integer::intValue).sum();
        }
    }
}
