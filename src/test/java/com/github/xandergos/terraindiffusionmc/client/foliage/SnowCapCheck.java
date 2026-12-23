package com.github.xandergos.terraindiffusionmc.client.foliage;

import com.github.xandergos.terraindiffusionmc.weather.snow.SnowCoverPayload;
import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Self-checking test (run its main) of the snow drawn on roofs and paths: its outline pixel by pixel against the blocks
 * themselves, how deep it is, and the packet that tells of it.
 */
public final class SnowCapCheck {
    private static int bad;

    private static void ok(boolean right, String what) {
        System.out.println((right ? "PASS " : "FAIL ") + what);
        if (!right) bad++;
    }

    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        List<BlockState> all = new ArrayList<>();
        for (Block b : List.of(Blocks.SPRUCE_STAIRS, Blocks.COBBLED_DEEPSLATE_SLAB, Blocks.DIRT_PATH, Blocks.FARMLAND)) all.addAll(b.getStateDefinition().getPossibleStates());
        int seen = 0, wrong = 0;
        for (BlockState s : all) {
            SnowCaps.Kind k = SnowCaps.kind(s);
            if (k == null) continue;
            seen++;
            int tops = SnowCaps.tops(s, k);
            for (int q = 0; q < 4; q++) if (SnowCaps.top(tops, q) != top(s, q)) wrong++;
        }
        ok(seen > 40 && wrong == 0, seen + " states: the heights of their tops are those of the game's own outline");
        outline(all);
        packs();
        flowers();
        depths();
        packet();
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private static int top(BlockState s, int q) {
        double x = 0.25 + 0.5 * (q & 1), z = 0.25 + 0.5 * (q >> 1), most = 0;
        for (AABB b : s.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).toAabbs()) if (x > b.minX && x < b.maxX && z > b.minZ && z < b.maxZ) most = Math.max(most, b.maxY);
        return (int) Math.round(16 * most);
    }

    /** Blocks beside each other as in a roof, at random: every pixel of snow that shows has one face, and no other has any. */
    private static void outline(List<BlockState> all) {
        List<BlockState> built = new ArrayList<>();
        for (BlockState s : all) if (SnowCaps.kind(s) != null) built.add(s);
        Random r = new Random(5);
        long faces = 0, missing = 0, twice = 0, hidden = 0;
        int most = 0, tries = 4000;
        for (int t = 0; t < tries; t++) {
            int[] tops = new int[5], deep = new int[5];   // here, and north, south, west, east of it
            for (int b = 0; b < 5; b++) {
                boolean snow = b == 0 || r.nextInt(3) > 0;
                if (snow) {
                    BlockState s = built.get(r.nextInt(built.size()));
                    tops[b] = SnowCaps.tops(s, SnowCaps.kind(s));
                    deep[b] = b == 0 ? 1 + r.nextInt(SnowCaps.MOST) : r.nextInt(SnowCaps.MOST + 1);
                } else if (r.nextBoolean()) {
                    tops[b] = 0x10101010;
                }
            }
            int[] here = heights(tops[0], deep[0]);
            int[][] around = new int[5][];
            for (int b = 1; b < 5; b++) around[b] = heights(tops[b], deep[b]);
            // count of faces by pixel: up, and by side
            int[] up = new int[256];
            int[][] side = new int[4][16 * 17 * 32];
            int[] n = {0};
            SnowCaps.draw(tops[0], deep[0], (d, q) -> {
                int b = d.ordinal() - 1, o = q ^ (d.getAxis() == Direction.Axis.X ? 1 : 2);
                return SnowCaps.top(tops[b], o) + deep[b];
            }, (d, x0, y0, z0, x1, y1, z1) -> {
                n[0]++;
                if (d == Direction.UP) {
                    for (int x = x0; x < x1; x++) for (int z = z0; z < z1; z++) if (here[x + 16 * z] == y1) up[x + 16 * z]++;
                } else {
                    boolean alongZ = d.getAxis() == Direction.Axis.X;
                    int at = alongZ ? x0 : z0, from = alongZ ? z0 : x0, to = alongZ ? z1 : x1;
                    for (int a = from; a < to; a++) for (int y = y0; y < y1; y++) side[d.ordinal() - 2][(y * 17 + at) * 16 + a]++;
                }
            });
            faces += n[0];
            most = Math.max(most, n[0]);
            for (int c : up) {
                if (c == 0) missing++;
                if (c > 1) twice++;
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                boolean alongZ = d.getAxis() == Direction.Axis.X;
                int out = alongZ ? d.getStepX() : d.getStepZ();
                for (int at = 0; at <= 16; at++) for (int a = 0; a < 16; a++) for (int y = 0; y < 32; y++) {
                    int in = out > 0 ? at - 1 : at, over = out > 0 ? at : at - 1;
                    int got = side[d.ordinal() - 2][(y * 17 + at) * 16 + a];
                    boolean want = false;
                    if (in >= 0 && in < 16) {
                        int i = alongZ ? in + 16 * a : a + 16 * in, o = Math.floorMod(over, 16);
                        int h = here[i], body = SnowCaps.top(tops[0], (alongZ ? in : a) / 8 + 2 * ((alongZ ? a : in) / 8));
                        int[] next = over >= 0 && over < 16 ? here : around[d.ordinal() - 1];
                        want = y >= body && y < h && y >= next[alongZ ? o + 16 * a : a + 16 * o];
                    }
                    if (want && got == 0) missing++;
                    if (want && got > 1) twice++;
                    if (!want && got > 0) hidden++;
                }
            }
        }
        ok(missing == 0 && twice == 0 && hidden == 0, String.format(Locale.ROOT, "%d blocks among others: every pixel of snow that shows is drawn once and no other "
                + "(%d missing, %d twice, %d hidden); %.1f faces a block, at most %d", tries, missing, twice, hidden, faces / (double) tries, most));
        // a roof of stairs: a course of them, the next one a block up and back
        BlockState stair = Blocks.SPRUCE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH);
        int tops = SnowCaps.tops(stair, SnowCaps.Kind.STAIRS);
        int[] n = {0};
        SnowCaps.draw(tops, 6, (d, q) -> d.getAxis() == Direction.Axis.X ? SnowCaps.top(tops, q ^ 1) + 6 : d == Direction.NORTH ? 32 : 0, (d, x0, y0, z0, x1, y1, z1) -> n[0]++);
        ok(n[0] == 4, "in the middle of a roof a stair takes " + n[0] + " faces");
    }

    private static int[] heights(int tops, int deep) {
        int[] h = new int[256];
        for (int k = 0; k < 256; k++) h[k] = SnowCaps.top(tops, (k & 15) / 8 + 2 * (k / 128)) + deep;
        return h;
    }

    /** Which models a pack may have for a block that snow is drawn on. */
    private static void packs() {
        BlockState stair = Blocks.STONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST), slab = Blocks.STONE_SLAB.defaultBlockState();
        int stairs = SnowCaps.tops(stair, SnowCaps.Kind.STAIRS), slabs = SnowCaps.tops(slab, SnowCaps.Kind.SLAB), path = SnowCaps.tops(Blocks.DIRT_PATH.defaultBlockState(), SnowCaps.Kind.GROUND);
        float[] low = {0, 0, 0, 16, 8, 16}, back = {8, 8, 0, 16, 16, 16};
        ok(SnowCapModel.usual(model(low, back), stairs) && SnowCapModel.usual(model(low), slabs) && SnowCapModel.usual(model(new float[]{0, 0, 0, 16, 15, 16}), path),
                "the game's own models of a stair, a slab and a path carry snow");
        ok(SnowCapModel.usual(model(low, new float[]{0, 0, 0, 8, 8, 16}, back), stairs), "as does a stair with a face twice");
        ok(!SnowCapModel.usual(model(new float[]{0, 0, 0, 16, 6, 16}), slabs), "a slab that a pack draws as a crate six pixels high does not");
        ok(!SnowCapModel.usual(model(low, back, new float[]{2, 8, 2, 4, 11, 4}), stairs), "nor a stair with moss standing on its step");
        ok(!SnowCapModel.usual(model(low, back, new float[]{-1, 6, 0, 0, 8, 16}), stairs), "nor one with an edge that hangs over");
        ok(!SnowCapModel.usual(model(low), stairs) && !SnowCapModel.usual(model(), slabs), "nor one with a piece missing, nor a block without any model");
        ok(!SnowCapModel.usual(model(low, new float[]{9, 8, 0, 16, 16, 16}), stairs), "nor one whose upper step stands back");
    }

    private static void flowers() {
        boolean kept = true, share = true;
        for (int e = 0; e <= WinterSections.ALL_OUT; e++) {
            int out = 0, n = 0;
            for (int x = 0; x < 400; x += 4) for (int z = 0; z < 400; z += 4) {
                n++;
                boolean here = FlowerModel.out(new BlockPos(x, 70, z), e);
                if (here) out++;
                kept &= !here || FlowerModel.out(new BlockPos(x, 70, z), Math.min(WinterSections.ALL_OUT, e + 1));
                for (int d = 1; d < 4; d++) kept &= FlowerModel.out(new BlockPos(x + d, 70, z), e) == here;
            }
            share &= Math.abs(out / (double) n - e / (double) WinterSections.ALL_OUT) < 0.02;
        }
        ok(kept && share, "flowers come out box by box, none and all at the ends, and one that is out stays so while it warms");
    }

    /** The faces of boxes, corners in pixels. */
    private static List<BlockStateModelPart> model(float[]... boxes) {
        List<BakedQuad> faces = new ArrayList<>();
        for (float[] b : boxes) {
            for (Direction d : Direction.values()) {
                Vector3fc[] v = new Vector3fc[4];
                int a = d.getAxis().ordinal(), at = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? a + 3 : a, s = (a + 1) % 3, t = (a + 2) % 3;
                for (int i = 0; i < 4; i++) {
                    float[] p = new float[3];
                    p[a] = b[at] / 16;
                    p[s] = b[i == 0 || i == 1 ? s : s + 3] / 16;
                    p[t] = b[i == 0 || i == 3 ? t : t + 3] / 16;
                    v[i] = new Vector3f(p[0], p[1], p[2]);
                }
                faces.add(new BakedQuad(v[0], v[1], v[2], v[3], 0, 0, 0, 0, d, null));
            }
        }
        return List.of((BlockStateModelPart) Proxy.newProxyInstance(SnowCapCheck.class.getClassLoader(), new Class<?>[]{BlockStateModelPart.class},
                (o, m, args) -> args != null && args.length == 1 && args[0] == null ? faces : List.of()));
    }

    private static void depths() {
        ok(SnowCaps.share(0) == 0.8f && SnowCaps.share(30) == 0.8f && Math.abs(SnowCaps.share(45) - 0.4f) < 1e-6 && SnowCaps.share(60) == 0f && SnowCaps.share(80) == 0f,
                "four fifths up to 30 degrees, half of that at 45, none from 60 on");
        boolean rises = true, near = true;
        int steps = 0, was = 0;
        for (int mm = 0; mm <= 3000; mm++) {
            int px = SnowCaps.pixels(SnowCaps.Kind.SLAB, mm / 1000f);
            rises &= px >= was;
            if (px != was) steps++;
            if (mm >= 15 && px < SnowCaps.MOST) near &= Math.abs(px - 0.8 * 16 * mm / 1000) <= 1.01;
            was = px;
        }
        ok(rises && near && was == SnowCaps.MOST, "deeper snow is drawn deeper, within a pixel, in " + steps + " steps");
        ok(SnowCaps.pixels(SnowCaps.Kind.STAIRS, 0.01f) == 0 && SnowCaps.pixels(SnowCaps.Kind.STAIRS, Float.NaN) == 0, "a centimetre does not show");
        ok(15 + SnowCaps.pixels(SnowCaps.Kind.GROUND, 1f) == 16 + 2, "a path's snow ends level with a layer of the game's own beside it");
    }

    private static void packet() {
        int ni = 3, nj = 2, n = 9;
        short[] mm = new short[ni * nj * n];
        for (int q = 0; q < mm.length; q++) mm[q] = (short) (100 * (q / n % ni) + 1000 * (q / n / ni) + 10 * (q % n));   // straight in every direction
        short[] tenths = new short[ni * nj * 2];
        for (int q = 0; q < tenths.length; q++) tenths[q] = (short) (-30 + 20 * (q / 2 % ni) + 50 * (q / 2 / ni) - 56 * (q % 2));
        SnowCoverPayload p = new SnowCoverPayload(3.75f, 63, -2, 5, ni, nj, 4, n, mm, tenths);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        SnowCoverPayload.CODEC.encode(buf, p);
        int bytes = buf.readableBytes();
        SnowCoverPayload back = SnowCoverPayload.CODEC.decode(buf);
        ok(back.equals(p) && back.i0() == -2 && back.j0() == 5 && back.seaLevel() == 63 && back.metresPerBlock() == 3.75f && buf.readableBytes() == 0, "the packet reads back as it was, " + bytes + " bytes");
        boolean right = true;
        Random r = new Random(3);
        for (int t = 0; t < 1000; t++) {
            double u = r.nextDouble() * 2, v = r.nextDouble(), h = r.nextDouble() * 8;
            double x = (u - 2 + 0.5) * 3840 / 3.75, y = 63 + (h + 4) * 100 / 3.75, z = (v + 5 + 0.5) * 3840 / 3.75;
            right &= Math.abs(back.depth(x, y, z) - (0.1 * u + v + 0.01 * h)) < 1e-4;
            right &= Math.abs(back.season(x, y, z) - (-3 + 2 * u + 5 * v - 0.7 * h)) < 1e-4;
        }
        ok(right && Math.abs(back.depth(-1e7, -1e4, -1e7)) < 1e-6 && Math.abs(back.depth(1e7, 1e4, 1e7) - 1.28) < 1e-5, "and gives depth and temperature between its points, and those of its ends beyond");
    }
}
