package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels;
import com.github.xandergos.terraindiffusionmc.pipeline.StandInModels;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Self-checking test of river mouths (run its main; argument GAMEDIR as for the golden check, then how many cells to lay).
 * On made-up ground ({@link StandInModels}), in cells where the drainage network brings a large river to the sea: what
 * all mouths of a river carry together is what the river above them carries.
 */
public final class RiverMouthCheck {
    /** Rivers from this discharge on (m³/s) are looked at: they are the ones that build deltas. */
    private static final float LARGE = 30f;
    /** A cell where a river of over 100 m³/s builds a delta and the coast leaves no room for a distributary: half its water was lost there. */
    private static final int[][] KNOWN = {{127, 39}};
    /** How far (native pixels) from the river's course a distributary may begin (courses are smoothed one by one). */
    private static final float NEAR = 4f;

    /** What reach r carries into the sea: its discharge where its lobe (which runs on into the sea and thins out) begins. */
    static float mouth(RiverRouter.Reach r) {
        int k = r.n - 1;
        while (k > 0 && r.discharge[k - 1] > r.discharge[k] * 1.0001f) k--;
        return r.discharge[k];
    }

    static float most(RiverRouter.Reach r) {
        float q = 0f;
        for (float v : r.discharge) q = Math.max(q, v);
        return q;
    }

    private static boolean beginsOn(RiverRouter.Reach arm, RiverRouter.Reach river) {
        for (int k = 0; k < river.n; k++) if (Math.hypot(arm.i[0] - river.i[k], arm.j[0] - river.j[k]) < NEAR) return true;
        return false;
    }

    /** The large rivers of a cell that end in the sea, as {what the river carries, what its mouths carry, how many mouths}. */
    static List<float[]> rivers(RiverRouter.CellRivers cell) {
        List<RiverRouter.Reach> all = new ArrayList<>();
        for (RiverRouter.Reach r : cell.reaches) if (r.kind != RiverRouter.OXBOW && r.kind != 3 && r.n > 2 && r.discharge != null) all.add(r);
        List<float[]> out = new ArrayList<>();
        for (RiverRouter.Reach river : all) {
            float above = most(river), sum = river.mouth ? mouth(river) : 0f;
            if (above < LARGE || river.mouth && all.stream().anyMatch(o -> o != river && most(o) >= most(river) && beginsOn(river, o))) continue;
            int mouths = river.mouth ? 1 : 0;
            for (RiverRouter.Reach arm : all) {
                if (arm == river || !arm.mouth || !beginsOn(arm, river)) continue;
                sum += mouth(arm);
                mouths++;
            }
            if (mouths > 0) out.add(new float[]{above, sum, mouths});
        }
        return out;
    }

    public static void main(String[] a) throws Exception {
        Path gameDir = Path.of(a[0]);
        int want = a.length > 1 ? Integer.parseInt(a[1]) : 6;
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Class<?> fl = Class.forName("net.fabricmc.loader.impl.FabricLoaderImpl");
        Object loader = fl.getField("INSTANCE").get(null);
        Method sgd = fl.getDeclaredMethod("setGameDir", Path.class);
        sgd.setAccessible(true);
        sgd.invoke(loader, gameDir);
        Field cfd = fl.getDeclaredField("configDir");
        cfd.setAccessible(true);
        cfd.set(loader, gameDir.resolve("config"));
        StandInModels.use();
        PipelineModels.load();
        Field scale = WorldScaleManager.class.getDeclaredField("currentScale");
        scale.setAccessible(true);
        scale.set(null, 8);
        ContinentSize.set(ContinentSize.DEFAULT);
        WorldPlanet.set(WorldPlanet.ENDLESS, ContinentSize.DEFAULT, 8);
        LocalTerrainProvider.init(4940325895194806924L);

        int bad = 0, seen = 0, split = 0;
        // the known cells, then those with a large river whose water goes to the sea from here
        List<int[]> look = new ArrayList<>(List.of(KNOWN));
        List<HydroNetwork.Cell> ends = new ArrayList<>();
        for (int b = 0; b < 40 && ends.size() < want; b++) {
            int i0 = 40 * (b % 8), j0 = 40 * (b / 8), n = 24;
            HydroNetwork.Cell[] cells = LocalTerrainProvider.getHydroCells(i0, j0, i0 + n, j0 + n);
            for (HydroNetwork.Cell c : cells) {
                if (ends.size() >= want || c.is(HydroNetwork.SEA) || !c.isRiver() || c.discharge() < 1.5f * LARGE) continue;
                int ri = c.receiverI() - i0, rj = c.receiverJ() - j0;
                if (ri >= 0 && rj >= 0 && ri < n && rj < n && cells[ri * n + rj].is(HydroNetwork.SEA)) ends.add(c);
            }
        }
        // (the river reaches the coast in the cell or in the one it drains to)
        for (HydroNetwork.Cell c : ends) {
            look.add(new int[]{c.ci(), c.cj()});
            look.add(new int[]{c.receiverI(), c.receiverJ()});
        }
        for (int[] c : look) {
            for (float[] r : rivers(LocalTerrainProvider.getRiverCells(c[0], c[1], c[0] + 1, c[1] + 1)[0])) {
                boolean good = Math.abs(r[1] - r[0]) <= 0.02f * r[0];
                seen++;
                if (r[2] > 1) split++;
                if (!good) bad++;
                System.out.printf(Locale.ROOT, "%s cell %d,%d: the river carries %.1f m3/s, its %d mouth(s) %.1f%n", good ? "ok   " : "FAIL ", c[0], c[1], r[0], (int) r[2], r[1]);
            }
        }
        System.out.printf("%d rivers, %d of them with several mouths, %d do not carry their water to the sea%n", seen, split, bad);
        System.exit(bad == 0 && seen > 0 ? 0 : 1);
    }
}
