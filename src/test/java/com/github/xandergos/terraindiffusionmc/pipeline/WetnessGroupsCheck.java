package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.FeatureVersions;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.world.WorldTectonics;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test (run its main with a folder for a game, which is made if need be; {@code gradle wetnessGroupsCheck}), on made-up models: the wetness index
 * and the other numbers of {@link TopoIndices} belong to the ground alone, bit for bit. Which blocks are read together depends on where a player came from, so
 * the same blocks are worked out one by one, all at once, by rows, and every other one first; and the ground they are worked out from is compared with that of a
 * wider window. With {@code all} after the folder at four places instead of two, and more can be named, as row,column in 30 m pixels.
 */
public class WetnessGroupsCheck {
    private static final int B = TopoIndices.B, M = TopoIndices.M, CH = TopoIndices.CHANNELS;
    /** Blocks along a side of a place, and pixels at its edges that would need the blocks beside it. */
    private static final int SIDE = 3, BAND = 12;
    /** A desert and a coast: the two of four where groups read without a rim ({@link TopoIndices#RIM}) are found out. */
    private static final int[][] PLACES = {{43577, 8657}, {24576, 576}};
    /** Hills and a mountain valley, with {@code all}. */
    private static final int[][] MORE = {{32913, 54417}, {35313, 13220}};
    private static final String[] NAMES = {"wetness index", "ice", "ground freed last", "distance to the sea", "exposure", "spring high water"};
    private static int bad;

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) bad++;
    }

    private static float[] window(WorldPipeline p, int i0, int j0, int i1, int j1) {
        return TopoIndices.window(p, LocalTerrainProvider.cacheStamp(), i0, j0, i1, j1);
    }

    /** Asks for the middle of blocks bi, bj on, h x w of them, for which no other is needed. */
    private static void ask(WorldPipeline p, int bi, int bj, int h, int w) {
        window(p, bi * B + BAND, bj * B + BAND, (bi + h) * B - BAND, (bj + w) * B - BAND);
    }

    /** What differs, by kind: how many pixels, by how much at most, and the first of them; empty: nothing. */
    private static String differs(float[] a, float[] b, int i0, int j0, int w) {
        StringBuilder s = new StringBuilder();
        int n = a.length / CH;
        for (int ch = 0; ch < CH; ch++) {
            int count = 0, first = -1;
            double most = 0;
            for (int k = ch * n; k < (ch + 1) * n; k++) {
                if (Float.floatToRawIntBits(a[k]) == Float.floatToRawIntBits(b[k])) continue;
                if (count++ == 0) first = k - ch * n;
                most = Math.max(most, Math.abs((double) a[k] - b[k]));
            }
            if (count > 0) s.append(String.format(Locale.ROOT, " %s: %d of %d pixels, by at most %.3g (pixel %d,%d: %s and %s);", NAMES[ch], count, n, most,
                    i0 + first / w, j0 + first % w, a[ch * n + first], b[ch * n + first]));
        }
        return s.toString();
    }

    public static void main(String[] a) throws Exception {
        Path game = Path.of(a[0]);
        StandInModels.files(game);
        StandInModels.use();
        BehindCheck.game(game);
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Field cs = WorldScaleManager.class.getDeclaredField("currentScale");
        cs.setAccessible(true);
        cs.set(null, 8);
        ContinentSize.set(ContinentSize.DEFAULT);
        FeatureVersions.applyNew();
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);
        WorldTectonics.set(WorldTectonics.PLACED);
        PipelineModels.load();
        LocalTerrainProvider.init(4940325895194806924L);
        WorldPipeline p = LocalTerrainProvider.livePipeline();
        Method empty = WorldCaches.class.getDeclaredMethod("empty");
        empty.setAccessible(true);
        List<int[]> places = new ArrayList<>(Arrays.asList(PLACES));
        for (int k = 1; k < a.length; k++) if (a[k].equals("all")) places.addAll(Arrays.asList(MORE));
        else places.add(Arrays.stream(a[k].split(",")).mapToInt(Integer::parseInt).toArray());
        for (int[] at : places) {
            int bi = Math.floorDiv(at[0], B), bj = Math.floorDiv(at[1], B);
            String name = "place " + at[0] + "," + at[1];
            // the ground
            int i0 = bi * B - M, j0 = bj * B - M, n = B + 2 * M, w = n + 2 * B;
            float[] one = TopoIndices.ground(p, i0, j0, n, n), more = TopoIndices.ground(p, i0 - B, j0 - B, w, w);
            int off = 0;
            for (int k = 0; k < one.length; k++) if (Float.floatToRawIntBits(one[k]) != Float.floatToRawIntBits(more[(k / n + B) * w + k % n + B])) off++;
            check(name + ", the ground of a block read alone and with what lies round it: " + off + " of " + one.length + " pixels differ", off == 0);
            // the numbers
            int wi0 = bi * B + BAND, wj0 = bj * B + BAND, wi1 = (bi + SIDE) * B - BAND, wj1 = (bj + SIDE) * B - BAND;
            float[] single = null;
            for (int way = 0; way < 4; way++) {
                empty.invoke(null);
                switch (way) {
                    case 0 -> {
                        for (int k = 0; k < SIDE * SIDE; k++) ask(p, bi + k / SIDE, bj + k % SIDE, 1, 1);
                    }
                    case 2 -> {
                        for (int k = 0; k < SIDE; k++) ask(p, bi + k, bj, 1, SIDE);
                    }
                    case 3 -> {
                        for (int k = 0; k < SIDE * SIDE; k += 2) ask(p, bi + k / SIDE, bj + k % SIDE, 1, 1);
                    }
                    default -> {
                    }
                }
                float[] d = window(p, wi0, wj0, wi1, wj1);
                if (way == 0) {
                    single = d;
                    continue;
                }
                String s = differs(single, d, wi0, wj0, wj1 - wj0);
                check(name + ", blocks one by one and " + (way == 1 ? "all at once" : way == 2 ? "row by row" : "every other one first") + ":" + (s.isEmpty() ? " the same" : s), s.isEmpty());
            }
        }
        System.out.println(bad == 0 ? "ALL PASS" : bad + " FAILED");
        System.exit(bad == 0 ? 0 : 1);
    }

    private WetnessGroupsCheck() {
    }
}
