package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.WaterDrag;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.VoxelShape;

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
    /**
     * What the sea does in each column, running or not: how much of its waves' energy comes there past the land (0..1), how
     * much the surf's sheet covers it (0..1), and how much of the water's look is the river's (0 where none runs, 1 in a
     * river; between the two over the last blocks before a mouth into still water of the same height); 0.
     */
    final float[] sea = new float[N * N * 4];
    /** The y of the top water block of each running column, MIN_VALUE elsewhere. */
    final int[] level = new int[N * N];
    /** Where the surface drops: the upper column (texel x, z), the way over the edge (x, z), its {@link #level}, the drop (blocks). */
    final java.util.List<int[]> falls = new java.util.ArrayList<>();
    /**
     * Each fall as the blocks have it: the height of the upper water's surface and of what the water comes down on, NaN
     * where no water falls (or none was looked for yet). The falls come from the terrain's map, which knows nothing of a
     * rock at the edge, of what was built or dug there, or of water that went another way.
     */
    final float[] fallTop, fallFoot;
    /**
     * For each column by a fall (its lip, the curtain before it and the columns beside these): the block y of the water it
     * falls from and of the water it falls to, each less a multiple of {@link #TURN}, the speed (blocks/s) at which the
     * river brings it to the lip, and 1 more than the y of the highest water in it, the curtain's too, again less a multiple
     * of {@link #TURN}. The river's other columns: only this last one, the speed 0; no river: zeros (null: there is no fall).
     * The packs tell the falling water's sides by it (td_photon_fall.glsl).
     */
    final float[] lips;
    /** (half floats hold whole numbers up to 2048) */
    static final int TURN = 1024;
    /** Goes up when {@link #look} finds a fall changed. */
    int looks;
    private int next;
    /** Whether a river runs anywhere in it. */
    final boolean rivers;

    /**
     * The sea's bed as the surf shows it, half floats: how deep it lies ({@link SurfField#shown}), 0 where none is known; what light it sends
     * back, red, green, blue. Null: none is to be seen anywhere.
     */
    final short[] bed;

    /** Where the rivers' flow comes from. */
    interface Source {
        boolean flow(int x, int z, RiverWater.Flow f);
    }

    /** Over how many blocks a river's own ripples give way to the sea's where it runs into it. */
    private static final int MOUTH = 12;

    /** @param seaTop the y of the sea's top water block */
    RiverSurface(int ox, int oz, Source source, float flood, float strength, SurfField surf, double reach, int seaTop) {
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
                level[k] = f.level - 1;   // (the flow's level is the first block of air)
                texels[k * 4] = f.dx * v * metre;
                texels[k * 4 + 1] = f.dz * v * metre;
                texels[k * 4 + 3] = 1f;
                // the fast water itself is smooth and dark, a few streaks aside from 2.5 m/s on: what is white in rapids is the
                // water below each drop and behind each rock (WakeField)
                float t = Math.max(0, Math.min(1, (v - 2.4f) / 3f));
                white[k] = t * t * (3 - 2 * t) * 0.07f;
                any = true;
            }
        }
        rivers = any;
        if (any) drops(white, metre);
        for (int k = 0; k < white.length; k++) texels[k * 4 + 2] = white[k];
        lips = falls.isEmpty() ? null : lips();
        fallTop = new float[falls.size()];
        fallFoot = new float[falls.size()];
        java.util.Arrays.fill(fallTop, Float.NaN);
        for (int k = 0; k < level.length; k++) {
            sea[k * 4] = 1;
            sea[k * 4 + 2] = level[k] == Integer.MIN_VALUE ? 0 : 1;
        }
        if (surf != null) {
            if (any) mouths(surf, seaTop);
            cover(surf, reach, seaTop);
            lee(surf);
        }
        bed = surf == null ? null : bed(surf);
    }

    private short[] bed(SurfField surf) {
        float[] deep = surf.shown();
        if (deep == null) return null;
        short[] bed = new short[N * N * 4];
        short[] of = new short[128 * 3];
        for (int k = 0; k < 128; k++) {
            float[] c = SurfMesh.bedColour(k);
            for (int d = 0; d < 3; d++) of[k * 3 + d] = Float.floatToFloat16(c[d]);
        }
        boolean any = false;
        for (int z = Math.max(0, surf.oz - oz); z < Math.min(N, surf.oz - oz + SurfField.N); z++) {
            for (int x = Math.max(0, surf.ox - ox); x < Math.min(N, surf.ox - ox + SurfField.N); x++) {
                int k = z * N + x, q = (z + oz - surf.oz) * SurfField.N + x + ox - surf.ox;
                bed[k * 4] = Float.floatToFloat16(deep[q]);
                System.arraycopy(of, (surf.bed[q] & 127) * 3, bed, k * 4 + 1, 3);
                any |= deep[q] > 0 && deep[q] < Bathymetry.DOWN;
            }
        }
        return any ? bed : null;
    }

    private float[] lips() {
        float[] lips = new float[N * N * 4];
        int[] high = new int[N * N];
        java.util.Arrays.fill(high, Integer.MIN_VALUE);
        // (how high the river stands is told everywhere: what is seen through its surface is told by it)
        for (int k = 0; k < level.length; k++) if (level[k] != Integer.MIN_VALUE) lips[k * 4 + 3] = 1f + Math.floorMod(level[k], TURN);
        for (int[] f : falls) {
            int q = f[1] * N + f[0], top = f[4], foot = top - f[5];
            float speed = (float) Math.hypot(texels[q * 4], texels[q * 4 + 1]);
            // (the curtain of falling water stands in the column before the lip; one more all round for its corners)
            for (int z = Math.min(f[1], f[1] + f[3]) - 1; z <= Math.max(f[1], f[1] + f[3]) + 1; z++) {
                for (int x = Math.min(f[0], f[0] + f[2]) - 1; x <= Math.max(f[0], f[0] + f[2]) + 1; x++) {
                    if (x < 0 || z < 0 || x >= N || z >= N) continue;
                    int k = z * N + x;
                    if (level[k] == Integer.MIN_VALUE || level[k] > top || high[k] > top || high[k] == top && lips[k * 4 + 2] >= speed) continue;
                    high[k] = top;
                    lips[k * 4] = Math.floorMod(top, TURN);
                    lips[k * 4 + 1] = Math.floorMod(foot, TURN);
                    lips[k * 4 + 2] = Math.max(speed, 0.01f);
                }
            }
        }
        // (up to where each of them holds water: the curtain's column up to the lip; below a step of one block there is none)
        for (int[] f : falls) {
            if (f[5] < 2) continue;
            int x = f[0] + f[2], z = f[1] + f[3], k = z * N + x;
            if (x >= 0 && z >= 0 && x < N && z < N && high[k] >= f[4]) lips[k * 4 + 3] = 1f + Math.floorMod(high[k], TURN);
        }
        return lips;
    }

    /** Looks at the blocks of the next {@code count} falls, round and round (client thread). */
    void look(BlockGetter world, int count) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int i = Math.min(count, fallTop.length); i > 0; i--) {
            int e = next;
            next = (next + 1) % fallTop.length;
            float top = fallTop[e], foot = fallFoot[e];
            see(world, falls.get(e), e, at);
            if (Float.compare(top, fallTop[e]) != 0 || foot != fallFoot[e] && !Float.isNaN(fallTop[e])) looks++;
        }
    }

    private void see(BlockGetter world, int[] f, int e, BlockPos.MutableBlockPos at) {
        int x = ox + f[0], z = oz + f[1], top = f[4], low = top - f[5];
        fallTop[e] = Float.NaN;
        FluidState upper = world.getFluidState(at.set(x, top, z));
        if (!upper.is(FluidTags.WATER) || world.getFluidState(at.set(x, top + 1, z)).is(FluidTags.WATER)) return;
        for (int y = top; y >= low - 1; y--) {
            BlockState b = world.getBlockState(at.set(x + f[2], y, z + f[3]));
            FluidState w = b.getFluidState();
            float foot = 0;
            if (w.is(FluidTags.WATER) && (w.isSource() || y <= low)) foot = w.getOwnHeight();   // (above that: the game's own falling water)
            VoxelShape s = b.getCollisionShape(world, at);
            if (!s.isEmpty()) foot = Math.max(foot, (float) s.max(Direction.Axis.Y));
            if (foot <= 0) continue;
            if (top + upper.getOwnHeight() - y - foot < 0.3f) return;
            fallFoot[e] = y + foot;
            fallTop[e] = top + upper.getOwnHeight();
            return;
        }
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

    /** Where a river at the sea's height runs into still water, its look changes to the sea's over {@link #MOUTH} blocks. */
    private void mouths(SurfField surf, int seaTop) {
        float[] way = new float[N * N];
        java.util.Arrays.fill(way, MOUTH);
        boolean some = false;
        for (int z = 1; z < N - 1; z++) {
            for (int x = 1; x < N - 1; x++) {
                int k = z * N + x;
                if (level[k] != seaTop) continue;
                for (int d = 0; d < 4; d++) {
                    int q = k + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? N : -N);
                    if (level[q] == Integer.MIN_VALUE && surf.groundAt(ox + q % N, oz + q / N) < 0) way[k] = 0.5f;
                }
                some |= way[k] < MOUTH;
            }
        }
        if (!some) return;
        // (the way through the river, not over the land beside it: to and fro until no bend is left to go round)
        for (int turn = 0; turn < 4; turn++) {
            int s = turn % 2 == 0 ? 1 : -1;
            for (int i = 0; i < N * N; i++) {
                int k = s > 0 ? i : N * N - 1 - i, x = k % N, z = k / N;
                if (x == 0 || z == 0 || x == N - 1 || z == N - 1 || level[k] != seaTop) continue;
                way[k] = Math.min(way[k], Math.min(Math.min(way[k - s], way[k - s * N]) + 1, Math.min(way[k - s * N - 1], way[k - s * N + 1]) + 1.4142f));
            }
        }
        for (int k = 0; k < way.length; k++) if (way[k] < MOUTH) sea[k * 4 + 2] = (float) SurfMesh.smooth01(way[k] / MOUTH);
    }

    /**
     * Water that lies behind land in the waves' way: minus the share of their energy that does not come there, where no
     * river's texel is near (its own share is mixed with those beside it).
     */
    private void lee(SurfField surf) {
        for (int z = 1; z < N - 1; z++) {
            for (int x = 1; x < N - 1; x++) {
                int k = z * N + x;
                sea[k * 4] = surf.open(ox + x + 0.5, oz + z + 0.5);
                boolean still = true;
                for (int d = 0; d < 9 && still; d++) still = level[k + (d / 3 - 1) * N + d % 3 - 1] == Integer.MIN_VALUE;
                // (known in the field's window; what lies past it is taken to be as open as its border)
                if (still) texels[k * 4 + 3] = sea[k * 4] - 1;
            }
        }
    }

    /** How far outside the surf's sheet the sea's own heave has gone to nothing (blocks). */
    private static final int CALM = 12;

    /**
     * Where the surf's sheet lies over the sea, up to its reach from the middle: 1 under all of it, going to 0 over
     * {@link #CALM} blocks outside, so that the sea lies level where the sheet's flat border meets it.
     */
    private void cover(SurfField surf, double reach, int seaTop) {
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
            if (level[q] == Integer.MIN_VALUE || level[q] == seaTop) {
                sea[q * 4 + 1] = (float) SurfMesh.smooth01(1 - away[q] / CALM);
                if (away[q] <= 0) sea[q * 4 + 2] = 0;   // (under the breakers' sheet the river's surface is the sheet's)
            }
            if (away[q] < CALM && texels[q * 4 + 3] == 0f) texels[q * 4 + 2] = Math.min(texels[q * 4 + 2], -(float) SurfMesh.smooth01(1 - away[q] / CALM));
        }
    }
}
