package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.WaterDrag;

/**
 * What the water's surface around the player does, one texel per block, for the shader packs ({@code uRiverTex}): the
 * rivers' flow at the speed that also carries swimmers, their white water, and where the surf's sheet lies. Pure data, made
 * off the render thread.
 *
 * <p>Texel: x, y the flow (blocks per second, x east, z south), z white water 0..1, or with a minus sign how much the surf's
 * sheet covers the sea here; w 1 where water runs.
 */
final class RiverSurface {
    static final int N = 256;

    final int ox, oz;
    final float[] texels = new float[N * N * 4];
    /** The y of the top water block of each running column, MIN_VALUE elsewhere. */
    final int[] level = new int[N * N];
    /** Where the surface drops: the upper column (texel x, z), the way over the edge (x, z), its {@link #level}, the drop (blocks). */
    final java.util.List<int[]> falls = new java.util.ArrayList<>();
    /** Whether a river runs anywhere in it. */
    final boolean rivers;

    /** Where the rivers' flow comes from. */
    interface Source {
        boolean flow(int x, int z, RiverWater.Flow f);
    }

    RiverSurface(int ox, int oz, Source source, float flood, float strength, SurfField surf, double reach) {
        this.ox = ox;
        this.oz = oz;
        RiverWater.Flow f = new RiverWater.Flow();
        float[] white = new float[N * N];
        boolean any = false;
        float metre = (float) WaterDrag.BLOCKS_PER_METRE * strength;
        for (int z = 0; z < N; z++) {
            for (int x = 0; x < N; x++) {
                int k = z * N + x;
                level[k] = Integer.MIN_VALUE;
                if (!source.flow(ox + x, oz + z, f)) continue;
                f.flood = flood;
                float v = f.now();
                level[k] = f.level;
                texels[k * 4] = f.dx * v * metre;
                texels[k * 4 + 1] = f.dz * v * metre;
                texels[k * 4 + 3] = 1f;
                // the fast water itself is smooth and dark but for some streaks from 1.7 m/s on: what is white in rapids
                // is the water below each drop
                float t = Math.max(0, Math.min(1, (v - 1.6f) / 2.6f));
                white[k] = t * t * (3 - 2 * t) * 0.2f;
                any = true;
            }
        }
        rivers = any;
        if (any) drops(white, metre);
        for (int k = 0; k < white.length; k++) texels[k * 4 + 2] = white[k];
        if (surf != null) cover(surf, reach);
    }

    /**
     * Below each drop of the water's surface the water is white: air it took along when it fell. That comes up again
     * while the water runs on, so the faster the water and the higher the drop, the longer the tail of foam; below the
     * step of a slow brook there is only a small patch.
     *
     * @param metre blocks per second of a m/s
     */
    private void drops(float[] white, float metre) {
        for (int z = 1; z < N - 1; z++) {
            for (int x = 1; x < N - 1; x++) {
                int k = z * N + x;
                if (level[k] == Integer.MIN_VALUE) continue;
                int drop = 0;
                for (int d = 0; d < 4; d++) {
                    int q = k + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? N : -N);
                    if (level[q] == Integer.MIN_VALUE || level[q] <= level[k]) continue;
                    drop = Math.max(drop, level[q] - level[k]);
                    falls.add(new int[]{q % N, q / N, d == 0 ? -1 : d == 1 ? 1 : 0, d == 2 ? -1 : d == 3 ? 1 : 0, level[q], level[q] - level[k]});
                }
                if (drop <= 0) continue;
                float dx = texels[k * 4], dz = texels[k * 4 + 1], l = (float) Math.hypot(dx, dz);
                if (l < 1e-3f) continue;
                dx /= l;
                dz /= l;
                float u = l / metre, strong = Math.min(1f, 0.25f + 0.2f * drop + 0.3f * u);
                float tail = Math.min(4f, 0.3f + (0.45f + 0.25f * drop) * Math.min(u, 3f));
                for (float s = 0; s <= 3.5f * tail + 1; s += 0.7f) {
                    int qx = Math.round(x + dx * s), qz = Math.round(z + dz * s);
                    if (qx < 0 || qz < 0 || qx >= N || qz >= N) break;
                    int q = qz * N + qx;
                    if (level[q] == Integer.MIN_VALUE) break;
                    white[q] = Math.max(white[q], strong * (float) Math.exp(-Math.max(0, s - 0.5f) / tail));
                }
            }
        }
    }

    /** How far outside the surf's sheet the sea's own heave has gone to nothing (blocks). */
    private static final int CALM = 12;

    /**
     * Where the surf's sheet lies over the sea, up to its reach from the middle: 1 under all of it, going to 0 over
     * {@link #CALM} blocks outside, so that the sea lies level where the sheet's flat border meets it.
     */
    private void cover(SurfField surf, double reach) {
        float[] away = new float[N * N];
        java.util.Arrays.fill(away, CALM);
        for (java.util.List<SurfField.Ray> chain : surf.chains) {
            for (SurfField.Ray r : chain) {
                for (int k = 0; k <= r.shore; k++) {
                    if (r.fade[k] * r.edge <= 0 || Math.hypot(r.x[k] - ox - N / 2.0, r.z[k] - oz - N / 2.0) >= reach) continue;
                    int x0 = (int) Math.floor(r.x[k]) - ox, z0 = (int) Math.floor(r.z[k]) - oz;
                    for (int d = 0; d < 9; d++) {
                        int x = x0 + d % 3 - 1, z = z0 + d / 3 - 1;
                        if (x < 0 || z < 0 || x >= N || z >= N) continue;
                        away[z * N + x] = 0;
                    }
                }
            }
        }
        // the distance to it: twice across the window, from corner to corner
        for (int way = 1; way >= -1; way -= 2) {
            for (int i = 0; i < N * N; i++) {
                int q = way > 0 ? i : N * N - 1 - i, x = q % N, z = q / N;
                float a = away[q];
                boolean px = x - way >= 0 && x - way < N, pz = z - way >= 0 && z - way < N;
                if (px) a = Math.min(a, away[q - way] + 1);
                if (pz) a = Math.min(a, away[q - way * N] + 1);
                if (px && pz) a = Math.min(a, away[q - way * N - way] + 1.4142f);
                if (pz && x + way >= 0 && x + way < N) a = Math.min(a, away[q - way * N + way] + 1.4142f);
                away[q] = a;
            }
        }
        for (int q = 0; q < N * N; q++) {
            if (away[q] < CALM && texels[q * 4 + 3] == 0f) texels[q * 4 + 2] = Math.min(texels[q * 4 + 2], -(float) SurfMesh.smooth01(1 - away[q] / CALM));
        }
    }
}
