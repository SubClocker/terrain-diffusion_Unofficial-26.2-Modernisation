package com.github.xandergos.terraindiffusionmc.hydro;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Winding rivers of up to a kilometre in width on made-up ground, for the golden check. Such a river's course is eased along
 * about its width, while its banks are asked for where it was drawn: once an edit asked for them at the eased place, in finished
 * worlds as well, and no place the check looked at had a river wide enough to show it. Near the middle of the world and far out,
 * with small bends and wide ones; a small river beside them, which is not eased.
 */
public final class WideRiver {
    private WideRiver() {
    }

    /** The courses as laid, in the world that is open; empty lists never (that is an error). */
    public static List<List<RiverRouter.Reach>> courses() throws Exception {
        Method rivers = LocalTerrainProvider.class.getDeclaredMethod("rivers");
        rivers.setAccessible(true);
        RiverRouter router = (RiverRouter) rivers.invoke(LocalTerrainProvider.getInstance());
        int cell = HydroNetwork.CELL, pad = RiverRouter.FineGround.PAD, w = cell + 2 * pad, samples = 32, px = cell / samples;
        List<List<RiverRouter.Reach>> all = new ArrayList<>();
        for (int[] at : new int[][]{{3, 5}, {-41, 17}, {954, 838}}) {
            for (float q : new float[]{20f, 800f, 6000f}) {
                for (float swing : new float[]{0.4f, 1.5f}) {
                    float[] fine = new float[w * w], low = new float[(samples + 2) * (samples + 2)];
                    for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) fine[y * w + x] = ground((y - pad + 0.5f) / px, (x - pad + 0.5f) / px, swing);
                    for (int y = 0; y < samples + 2; y++) for (int x = 0; x < samples + 2; x++) low[y * (samples + 2) + x] = ground(y - 0.5f, x - 0.5f, swing);
                    Object poly = RiverMouthCheck.course(router, at[0], at[1], fine, low, q);
                    Method add = poly.getClass().getDeclaredMethod("add", float.class, float.class, float.class, float.class, boolean.class),
                            lay = poly.getClass().getDeclaredMethod("toReaches", List.class);
                    add.setAccessible(true);
                    lay.setAccessible(true);
                    int n = 0;
                    for (float r = 3f; r <= 29f; r += 0.25f, n++) add.invoke(poly, r, middle(r, swing), 2f + 0.8f * (29f - r), q, false);
                    Field end = poly.getClass().getDeclaredField("interiorEnd");
                    end.setAccessible(true);
                    end.setInt(poly, n - 1);
                    List<RiverRouter.Reach> out = new ArrayList<>();
                    lay.invoke(poly, out);
                    if (out.isEmpty()) throw new IllegalStateException("no course laid");
                    all.add(out);
                }
            }
        }
        return all;
    }

    /** Where (column, in samples of 240 m) the river runs in row r: two waves, so it is nowhere quite straight. */
    private static float middle(float r, float swing) {
        return 16f + swing * (float) (Math.sin(r * 0.9) + 0.5 * Math.sin(r * 2.3 + 1));
    }

    /** A valley 2 km across (m), falling along the river, with low hills beside it. */
    private static float ground(float r, float c, float swing) {
        float off = Math.abs(c - middle(r, swing));
        return 4f + 0.8f * (29f - r) + 12f * Math.max(0f, off - 4f) + 2f * (float) Math.sin(c * 1.7 + r);
    }
}
