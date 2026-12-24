package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.WorldCachesCheck;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Self-checking test of the store of river cells ({@link RiverRouter#cell}; run its main; a moment). It holds 256 cells and
 * no more than 75 MB, and that must be enough: with cells as dense as the densest measured, neither a flight straight ahead
 * with 32 chunks in view nor one with the far view of 8 km may ask for a cell again that was let go. A metre world, where a
 * cell is 7,680 blocks across and winding brooks make it dense.
 */
public final class RiverStoreCheck {
    /** The most vertices found in one cell of a metre world (23,000 in 18 cells of recorded land), and a third more. */
    private static final int DENSEST = 31_000;
    /** How far (m) beyond a tile its rivers, valleys and cliffs are asked for, and the size of a tile. */
    private static final double BESIDE = 2_000, TILE = 256;
    private static final double CELL_M = HydroNetwork.CELL * RESOLUTION();
    private static int wrong;

    private static double RESOLUTION() {
        try {
            WorldCachesCheck.game();   // (the river classes ask for the game's folder and the size of a pixel as they load)
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return RiverRouter.RES;
    }

    private static void check(boolean good, String what, Object... a) {
        System.out.println((good ? "ok   " : "WRONG ") + String.format(Locale.ROOT, what, a));
        if (!good) wrong++;
    }

    /** A router without a world: only its store is used. */
    private static final class Store {
        final Object router;
        final Method keep;
        final Map<Long, RiverRouter.CellRivers> cells;
        final Field kept;
        int mostCells, mostVertices;

        @SuppressWarnings("unchecked")
        Store() throws Exception {
            Constructor<?> c = RiverRouter.class.getDeclaredConstructors()[0];
            c.setAccessible(true);
            Object[] none = new Object[c.getParameterCount()];
            for (int k = 0; k < none.length; k++) if (c.getParameterTypes()[k] == long.class) none[k] = 5L;
            router = c.newInstance(none);
            keep = RiverRouter.class.getDeclaredMethod("keep", long.class, RiverRouter.CellRivers.class);
            keep.setAccessible(true);
            Field f = RiverRouter.class.getDeclaredField("cache");
            f.setAccessible(true);
            cells = (Map<Long, RiverRouter.CellRivers>) f.get(router);
            kept = RiverRouter.class.getDeclaredField("kept");
            kept.setAccessible(true);
        }

        /** Asks for a cell as {@code cell()} does; true where it had to be worked out. */
        boolean ask(int ci, int cj, int vertices) throws Exception {
            long key = ((long) ci << 32) ^ (cj & 0xffffffffL);
            if (cells.get(key) != null) return false;
            float[] none = new float[vertices];
            List<RiverRouter.Reach> one = new ArrayList<>();
            if (vertices > 0) one.add(new RiverRouter.Reach(none, none, none, none, none, none, none, false, none, none, none, none));
            keep.invoke(router, key, new RiverRouter.CellRivers(ci, cj, one, new ArrayList<>(), 0f, null));
            mostCells = Math.max(mostCells, cells.size());
            mostVertices = Math.max(mostVertices, kept.getInt(router));
            return true;
        }
    }

    /** Flies 300 km straight ahead, asking tile by tile for all that comes into view, the near ones again and again. */
    private static void flight(String what, double view, double angle) throws Exception {
        Store s = new Store();
        Set<Long> made = new HashSet<>();
        Random dice = new Random(3);
        int twice = 0, all = 0, inView = 0;
        double z = 19_876_543, x = -3_210_987;
        for (double way = 0; way < 300_000; way += TILE) {
            double pz = z + way * Math.sin(angle), px = x + way * Math.cos(angle);
            int a0 = (int) Math.floor((pz - view - BESIDE) / CELL_M), a1 = (int) Math.floor((pz + view + BESIDE) / CELL_M);
            int b0 = (int) Math.floor((px - view - BESIDE) / CELL_M), b1 = (int) Math.floor((px + view + BESIDE) / CELL_M);
            inView = Math.max(inView, (a1 - a0 + 1) * (b1 - b0 + 1));
            List<int[]> want = new ArrayList<>();
            for (int a = a0; a <= a1; a++) for (int b = b0; b <= b1; b++) want.add(new int[]{a, b});
            java.util.Collections.shuffle(want, dice);
            for (int[] c : want) {
                if (!s.ask(c[0], c[1], DENSEST)) continue;
                all++;
                if (!made.add(((long) c[0] << 32) ^ (c[1] & 0xffffffffL))) twice++;
            }
        }
        check(twice == 0, "%s, %.0f degrees: %d cells worked out, %d of them twice; up to %d in view, up to %d kept (%.0f MB)", what, Math.toDegrees(angle),
                all, twice, inView, s.mostCells, s.mostVertices * 63e-6);
    }

    public static void main(String[] args) throws Exception {
        for (int vertices : new int[]{0, 3_000, DENSEST}) {
            Store s = new Store();
            for (int k = 0; k < 600; k++) s.ask(k, 0, vertices);
            int n = s.cells.size(), want = vertices == 0 ? 256 : Math.min(256, 1_200_000 / vertices);
            check(n == want && s.kept.getInt(s.router) == n * vertices && s.cells.containsKey(599L << 32) && s.cells.containsKey((600L - n) << 32) && !s.cells.containsKey((599L - n) << 32),
                    "cells of %d vertices: the last %d are kept, %d vertices", vertices, n, s.kept.getInt(s.router));
        }
        for (double angle : new double[]{0, 0.3, Math.PI / 4, 2.2}) {
            flight("32 chunks", 512, angle);
            flight("far view of 8 km", 8_000, angle);
        }
        System.out.println(wrong == 0 ? "all good" : "FAILED: " + wrong);
        System.exit(wrong == 0 ? 0 : 1);
    }
}
