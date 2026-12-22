package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.PipelineModels;
import com.github.xandergos.terraindiffusionmc.pipeline.StandInModels;
import com.github.xandergos.terraindiffusionmc.world.ContinentSize;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldPlanet;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Self-checking test of river mouths (run its main; argument GAMEDIR as for the golden check, then how many cells to lay).
 * On made-up ground ({@link StandInModels}), in cells where the drainage network brings a large river to the sea: what
 * all mouths of a river carry together is what the river above them carries. And beside a small inlet that a river's channel
 * cuts into on its way down to the sea, its water stands open over no lower ground: it leaves by its mouth, not at its side.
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

    /** Native row of the made-up coast in its cell, and the column a river comes down to it along. */
    private static final int COAST = 150, COURSE = 128;

    /** Made-up ground (m): a coast, and beside the last 120 m of the river before it a small inlet. */
    private static float ground(float i, float j) {
        float land = Math.min(40f, 6f * (COAST - i)), shore = COURSE - 1.5f - 4f * Math.max(0f, COAST - 4f - i);
        return Math.max(-20f, Math.min(land, 8f * (j - shore)));
    }

    /**
     * Carves a river 140 m wide that falls 30 m over its last 300 m to the sea, past the inlet, and counts the blocks of its
     * water over the sea's level that have a lower block without water beside them.
     */
    static int sideLeaks() throws Exception {
        int ci = 4, cj = 4, c = HydroNetwork.CELL, scale = 8, n = 111;
        float[] i = new float[n], j = new float[n], level = new float[n], half = new float[n], depth = new float[n], bank = new float[n],
                limit = new float[n], along = new float[n], detail = new float[n], q = new float[n];
        for (int k = 0; k < n; k++) {
            i[k] = ci * c + 45.3f + k;
            j[k] = cj * c + COURSE;
            along[k] = 30f * k;
            level[k] = Math.max(0f, Math.min(30f + 0.02f * (COAST - 10 - i[k] + ci * c), 3f * (COAST - 0.5f - i[k] + ci * c)));
            half[k] = 70f;
            depth[k] = 8f;
            bank[k] = RiverRouter.bankM(half[k]);
            limit[k] = 600f;
            detail[k] = 1f;
            q[k] = 300f;
        }
        RiverRouter.Reach r = new RiverRouter.Reach(i, j, level, half, depth, bank, limit, true, along, null, null, detail);
        r.discharge = q;
        r.kind = 1;
        int w = c + 80;
        float[] g = new float[w * w];
        for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) g[y * w + x] = ground(y - 40 + 0.5f, x - 40 + 0.5f);
        List<RiverRouter.Reach> reaches = new ArrayList<>(List.of(r));
        ValleyShape.apply(reaches, new RiverRouter.FineGround(g, ci * c - 40, cj * c - 40, w), ci, cj);
        // a router that knows this river alone
        RiverRouter router = new RiverRouter(null, null, null, 1L);
        Method made = RiverRouter.class.getDeclaredMethod("madeFor");
        Field madeFor = RiverRouter.class.getDeclaredField("madeFor"), cache = RiverRouter.class.getDeclaredField("cache");
        made.setAccessible(true);
        madeFor.setAccessible(true);
        cache.setAccessible(true);
        madeFor.set(router, made.invoke(router));
        @SuppressWarnings("unchecked") Map<Long, RiverRouter.CellRivers> cells = (Map<Long, RiverRouter.CellRivers>) cache.get(router);
        for (int a = -1; a <= 1; a++) {
            for (int b = -1; b <= 1; b++) {
                cells.put(((long) (ci + a) << 32) ^ ((cj + b) & 0xffffffffL),
                        new RiverRouter.CellRivers(ci + a, cj + b, a == 0 && b == 0 ? reaches : new ArrayList<>(), new ArrayList<>(), 0f, null));
            }
        }
        // the last 500 m or so before the coast, and as much of the sea
        int size = 258, i0 = (ci * c + COAST) * scale - 129, j0 = (cj * c + COURSE) * scale - 129;
        float[] elev = new float[size * size];
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) elev[y * size + x] = ground((i0 + y + 0.5f) / scale - ci * c, (j0 + x + 0.5f) / scale - cj * c);
        Method carve = Class.forName("com.github.xandergos.terraindiffusionmc.pipeline.RiverCarver").getDeclaredMethod("carve", float[].class, int.class,
                int.class, int.class, int.class, int.class, RiverRouter.class);
        carve.setAccessible(true);
        Object result = carve.invoke(null, elev, size, size, i0, j0, scale, router);
        Method of = result.getClass().getDeclaredMethod("water");
        of.setAccessible(true);
        short[] water = (short[]) of.invoke(result);
        int leaks = 0, over = 0, sea = HeightConverter.convertToMinecraftHeight((short) 0, scale);
        for (int y = 1; y < size - 1; y++) {
            for (int x = 1; x < size - 1; x++) {
                int p = y * size + x;
                if (water[p] == Short.MIN_VALUE) continue;
                int top = HeightConverter.convertToMinecraftHeight(water[p], scale);
                if (top <= sea) continue;
                over++;
                boolean open = false;
                for (int o : new int[]{p - size, p + size, p - 1, p + 1}) {
                    open |= water[o] == Short.MIN_VALUE && HeightConverter.convertToMinecraftHeight((short) Math.floor(elev[o]), scale) < top;
                }
                if (open) leaks++;
            }
        }
        if (over == 0) throw new IllegalStateException("no river was carved");
        System.out.printf("%s beside the inlet: %d of %d blocks of the river's water over the sea stand open at the side%n", leaks == 0 ? "ok   " : "FAIL ", leaks, over);
        return leaks;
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

        int bad = 0, seen = 0, split = 0, leaks = sideLeaks();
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
        System.exit(bad == 0 && seen > 0 && leaks == 0 ? 0 : 1);
    }
}
