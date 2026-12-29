package com.github.xandergos.terraindiffusionmc.pipeline;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.explorer.FarGround;
import com.github.xandergos.terraindiffusionmc.far.FarTile;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraFeature;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;

/**
 * Where somebody can begin, in land that is known already: level enough to walk away from there, dry, and with few trees. First
 * roughly on ground of 30 m from point to point, then block by block with the trunks that will stand there.
 */
public final class SpawnGround {
    /** Blocks somebody should be able to walk straight ahead, and in how many of the eight directions at least. */
    static final int WAY = 20, WAYS = 4;
    /** Points round a place that have to be level and dry as well; the most they may differ in height (m). */
    private static final int ROUND = 2;
    private static final float LEVEL = 9f;
    /** Trunks within {@link #NEAR} blocks that are still a light forest, about one on 6 x 6 blocks. */
    static final int NEAR = 12, LIGHT = 12;
    private static final int[][] TO = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};

    private SpawnGround() {
    }

    /** The trunks of the big trees and shrubs rooted in a chunk, as x, z; null where nobody knows them. */
    interface Trunks {
        List<int[]> in(int chunkX, int chunkZ);
    }

    /** A place: the ways that are free from there, the trunks near it, how far its height and that of the ground around differ. */
    record Place(int x, int z, int ways, int trunks, int relief) {
        boolean good() {
            return ways >= WAYS && trunks <= LIGHT;
        }

        /** Free ways first; then the fewest trees and the most even ground. */
        boolean betterThan(Place o) {
            if (o == null) return true;
            if (good() != o.good()) return good();
            return 20 * Math.min(ways, 6) - 2 * Math.min(trunks, 40) - relief > 20 * Math.min(o.ways, 6) - 2 * Math.min(o.trunks, 40) - o.relief;
        }
    }

    /** Land nobody wants to begin on: water, ice, mires, bare scree and cliffs. */
    static boolean poor(TDBiome b) {
        return b == null || b.ocean || b.group == TDBiome.Group.WETLAND || b.group == TDBiome.Group.POLAR || switch (b) {
            case ALPINE_GLACIER, ALPINE_SCREE, SEA_CLIFFS, SALT_MARSH, LAVA_TUBES, SLOT_CANYONS, KARST_STONE_FOREST, WET_SEDGE_TUNDRA, FLOODED_GRASSLAND, FLOODED_SAVANNA -> true;
            default -> false;
        };
    }

    /** Land full of small pools a block deep that come with the plants, where no map of the ground shows them: a twentieth of it and more. Walking there ends in one every few steps. */
    static boolean pools(TDBiome b) {
        return b != null && switch (b) {
            case WET_MEADOW, TUSSOCK_SEDGE_MEADOW, PRAIRIE_POTHOLES, MURUNDU_SAVANNA, BLACK_SPRUCE_MUSKEG, BOFEDAL, PALSA_MIRE, SHRUB_TUNDRA, TIDAL_MUDFLATS, TRAVERTINE_TERRACES -> true;
            default -> false;
        };
    }

    private static boolean wooded(TDBiome b) {
        return b.group == TDBiome.Group.FOREST || b.group == TDBiome.Group.TEMPERATE_RAINFOREST || b.path.endsWith("_forest");
    }

    /**
     * Points (column, row) of a far tile worth a closer look, the best first and none beside another: level, dry and not poor all
     * round, the nearest to ({@code col}, {@code row}) first, one in open country before one in a forest up to 2 km nearer.
     *
     * @param pools whether land full of small pools will do as well
     */
    static List<int[]> level(FarTile t, int col, int row, int most, boolean pools) {
        int n = t.side();
        List<double[]> found = new ArrayList<>();
        for (int r = ROUND + 1; r < n - ROUND - 1; r++) {
            next:
            for (int c = ROUND + 1; c < n - ROUND - 1; c++) {
                float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                for (int i = -ROUND; i <= ROUND; i++) {
                    for (int j = -ROUND; j <= ROUND; j++) {
                        int p = (r + i) * n + c + j;
                        float m = t.metres()[p];
                        TDBiome b = TDBiome.byId(t.biome()[p] & 0xff);
                        if (m < 2 || t.water() != null && t.water().share()[p] != 0 || poor(b) || !pools && pools(b)) continue next;
                        lo = Math.min(lo, m);
                        hi = Math.max(hi, m);
                    }
                }
                if (hi - lo > LEVEL) continue;
                found.add(new double[]{Math.hypot(c - col, r - row) + 4 * (hi - lo) + (wooded(TDBiome.byId(t.biome()[r * n + c] & 0xff)) ? 64 : 0), c, r});
            }
        }
        found.sort((a, b) -> Double.compare(a[0], b[0]));
        List<int[]> out = new ArrayList<>();
        next:
        for (double[] f : found) {
            for (int[] o : out) if (Math.max(Math.abs(o[0] - f[1]), Math.abs(o[1] - f[2])) < 10) continue next;
            out.add(new int[]{(int) f[1], (int) f[2]});
            if (out.size() == most) break;
        }
        return out;
    }

    /** How many places are looked at block by block, each for a tile of blocks. */
    private static final int TRIES = 4;

    /**
     * A place to begin at near column {@code x}, {@code z}, within half a tile of far land (3.8 km at one block to the metre);
     * null when none was found that anybody could walk away from. The far tile is the one the distant view needs first.
     */
    static Place near(LocalTerrainProvider provider, int x, int z, LocalTerrainProvider.Wish wish) throws Exception {
        int bpp = WorldScaleManager.getCurrentScale(), side = FarGround.SIDE, size = TerrainDiffusionConfig.tileSize();
        int px = Math.floorDiv(x, bpp), pz = Math.floorDiv(z, bpp), tj = Math.floorDiv(px, side), ti = Math.floorDiv(pz, side);
        FarTile far = FarGround.tile(0, ti, tj, wish);
        long seed = LocalTerrainProvider.getSeed();
        Trunks trunks = (cx, cz) -> FloraFeature.trunks(provider, seed, cx, cz);
        Place best = null;
        for (boolean pools : new boolean[]{false, true}) {   // (among pools only where there is nothing good without them)
            List<int[]> looked = new ArrayList<>();
            for (int[] p : level(far, px - tj * side, pz - ti * side, TRIES, pools)) {
                int bx = (tj * side + p[0]) * bpp + bpp / 2, bz = (ti * side + p[1]) * bpp + bpp / 2;
                int x0 = Math.floorDiv(bx, size) * size, z0 = Math.floorDiv(bz, size) * size;
                if (looked.stream().anyMatch(o -> o[0] == x0 && o[1] == z0)) continue;
                looked.add(new int[]{x0, z0});
                Place here = best(provider.fetchHeightmap(z0, x0, z0 + size, x0 + size), x0, z0, trunks, m -> HeightConverter.convertToMinecraftHeight((short) m), pools);
                if (here != null && here.betterThan(best)) best = here;
                if (best != null && best.good()) return best;
            }
        }
        return best;
    }

    /** The best place of a tile whose first column is ({@code x0}, {@code z0}), {@code block} giving the block's height for metres; null when there is none to walk from at all. */
    static Place best(LocalTerrainProvider.HeightmapData d, int x0, int z0, Trunks trunks, IntUnaryOperator block, boolean pools) {
        int n = d.width, edge = WAY + 4;
        int[] y = new int[n * n];
        boolean[] bad = new boolean[n * n];
        for (int r = 0; r < n; r++) {
            for (int c = 0; c < n; c++) {
                y[r * n + c] = block.applyAsInt(d.heightmap[r][c]);
                TDBiome b = TDBiome.byId(d.biomeIds[r][c]);
                bad[r * n + c] = d.heightmap[r][c] < 1 || d.water != null && d.water[r][c] != LocalTerrainProvider.HeightmapData.NO_WATER || poor(b) || !pools && pools(b);
            }
        }
        Map<Long, List<int[]>> known = new HashMap<>();
        Place best = null;
        for (int r = edge; r < n - edge; r += 4) {
            for (int c = edge; c < n - edge; c += 4) {
                if (bad[r * n + c] || ways(y, bad, n, c, r, null) < WAYS) continue;
                List<int[]> near = new ArrayList<>();
                int count = 0;
                for (int cz = z0 + r - edge >> 4; cz <= z0 + r + edge >> 4; cz++) {
                    for (int cx = x0 + c - edge >> 4; cx <= x0 + c + edge >> 4; cx++) {
                        int fx = cx, fz = cz;
                        List<int[]> in = trunks == null ? List.of() : known.computeIfAbsent((long) cx << 32 ^ cz & 0xffffffffL, k -> {
                            List<int[]> l = trunks.in(fx, fz);
                            return l == null ? List.of() : l;
                        });
                        for (int[] t : in) {
                            int tc = t[0] - x0, tr = t[1] - z0;
                            near.add(new int[]{tc, tr});
                            if (Math.hypot(tc - c, tr - r) <= NEAR) count++;
                        }
                    }
                }
                int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                for (int i = -WAY; i <= WAY; i++) {
                    for (int j = -WAY; j <= WAY; j++) {
                        int h = y[(r + i) * n + c + j];
                        lo = Math.min(lo, h);
                        hi = Math.max(hi, h);
                    }
                }
                Place p = new Place(x0 + c, z0 + r, ways(y, bad, n, c, r, near), count, hi - lo);
                if (p.ways > 0 && p.betterThan(best)) best = p;
            }
        }
        return best;
    }

    /** In how many of the eight directions somebody comes {@link #WAY} blocks far: up or down one block at a time, not through water, and no trunk within two blocks. */
    static int ways(int[] y, boolean[] bad, int n, int c, int r, List<int[]> trunks) {
        int free = 0;
        next:
        for (int[] to : TO) {
            double l = Math.hypot(to[0], to[1]), dc = to[0] / l, dr = to[1] / l;
            int before = y[r * n + c];
            for (int s = 1; s <= WAY; s++) {
                int p = (int) Math.round(r + dr * s) * n + (int) Math.round(c + dc * s);
                if (bad[p] || Math.abs(y[p] - before) > 1) continue next;
                before = y[p];
            }
            if (trunks != null) {
                for (int[] t : trunks) {
                    double u = Math.clamp((t[0] - c) * dc + (t[1] - r) * dr, 0, WAY);
                    if (Math.hypot(t[0] - c - u * dc, t[1] - r - u * dr) < 2) continue next;
                }
            }
            free++;
        }
        return free;
    }
}
