package com.github.xandergos.terraindiffusionmc.worldgen.periglacial;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveWays;
import com.github.xandergos.terraindiffusionmc.worldgen.wetland.PeatBog;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/**
 * Draws patterned ground ({@link PatternedGround}) and peat bogs ({@link PeatBog}) into the surface of a chunk,
 * after the surface rules and before the vegetation, in every biome of the mod (the climate and the biome decide
 * where). Reads and writes only the chunk's own columns; everything it decides is a pure function of position,
 * so the patterns join across chunk borders. Houses, ways and fields are drained and levelled: nothing of it lies there,
 * and a raised bog rises towards them no steeper than a block for each block of way.
 */
public class ColdGroundFeature extends Feature<NoneFeatureConfiguration> {
    public ColdGroundFeature() {
        super(NoneFeatureConfiguration.CODEC);
    }

    /** Whether the noise pools of a biome are replaced by the bog pools, flarks and polygon ponds drawn here. */
    public static boolean replacesNoisePools(String biomePath) {
        if (TerrainDiffusionConfig.peatBogs() && PeatBog.replacesPools(biomePath)) return true;
        return TerrainDiffusionConfig.patternedGround() && biomePath.equals("wet_sedge_tundra");
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        boolean pg = TerrainDiffusionConfig.patternedGround(), pb = TerrainDiffusionConfig.peatBogs();
        if (!pg && !pb) return false;
        if (!SeaLevelShift.isOurs(ctx.chunkGenerator()) || LocalTerrainProvider.getInstance() == null) return false;
        WorldGenLevel level = ctx.level();
        int cx = ctx.origin().getX() & ~15, cz = ctx.origin().getZ() & ~15;
        TileTerrain t = TileTerrain.get();
        boolean done = false;
        if (pg) done |= patterned(level, t, cx, cz);
        if (pb) done |= bogs(level, t, cx, cz);
        return done;
    }

    // ---- what people use ---------------------------------------------------------------------------------------

    /** How far round a column people are looked for (blocks), and the side of the field of ways: the chunk, its ring and that far. */
    private static final int FAR = 8, AWAY = 18 + 2 * FAR;

    /** The way from each column of the chunk and of a ring round it to the next one that people built on, tread or till, up to {@link #FAR}; null where nobody is near. */
    private static byte[] away(int cx, int cz) {
        if (!SettlementVeto.ready(cx, cz)) return null;
        byte[] d = new byte[AWAY * AWAY];
        boolean any = false;
        for (int i = 0; i < d.length; i++) {
            boolean used = SettlementVeto.used(cx - 1 - FAR + i % AWAY, cz - 1 - FAR + i / AWAY, 0);
            any |= used;
            d[i] = used ? 0 : (byte) (FAR + 1);
        }
        if (!any) return null;
        for (int turn = 0; turn < 2; turn++) {
            for (int k = 0; k < d.length; k++) {
                int i = turn == 0 ? k : d.length - 1 - k, x = i % AWAY, z = i / AWAY;
                for (int n = 0; n < 9; n++) {
                    int ox = x + n % 3 - 1, oz = z + n / 3 - 1;
                    if (ox >= 0 && oz >= 0 && ox < AWAY && oz < AWAY) d[i] = (byte) Math.min(d[i], d[oz * AWAY + ox] + 1);
                }
            }
        }
        return d;
    }

    /** That way for the column (dx, dz) of the chunk (-1..16). */
    private static int away(byte[] d, int dx, int dz) {
        return d == null ? FAR + 1 : d[(dz + 1 + FAR) * AWAY + dx + 1 + FAR];
    }

    /** The rise of a bog at a column so far from what people use. */
    private static int rise(int raise, int away) {
        return away > FAR ? raise : Math.min(raise, Math.max(0, away - 1));
    }

    // ---- patterned ground -----------------------------------------------------------------------------------

    private static boolean patterned(WorldGenLevel level, ColdTerrain t, int cx, int cz) {
        // quick test: a biome of the chunk could carry patterned ground
        boolean any = false;
        for (int j = 0; j < 4 && !any; j++)
            for (int i = 0; i < 4 && !any; i++) any = PatternedGround.anyAffinity(t.biome(cx + 4 * i + 2, cz + 4 * j + 2));
        if (!any) return false;
        byte[] plan = PatternedGround.plan(t, cx, cz);
        if (plan == null) return false;
        double mpb = t.metresPerBlock();
        long seed = t.seed();
        byte[] people = away(cx, cz);
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int[] top = new int[256];
        boolean[] ground = new boolean[256];
        for (int k = 0; k < 256; k++) {
            int x = cx + (k & 15), z = cz + (k >> 4);
            top[k] = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
            BlockState s = level.getBlockState(p.set(x, top[k], z));
            BlockState above = level.getBlockState(p.set(x, top[k] + 1, z));
            ground[k] = isGround(s) && above.getFluidState().isEmpty();
        }
        boolean placed = false;
        for (int k = 0; k < 256; k++) {
            byte code = plan[k];
            if (code == PatternedGround.NONE || !ground[k]) continue;
            // no stones, frost cracks or ponds on what people use, and no water or trough at its very edge
            if (away(people, k & 15, k >> 4) <= (code == PatternedGround.POND ? 2 : code == PatternedGround.TROUGH ? 1 : 0)) continue;
            int x = cx + (k & 15), z = cz + (k >> 4), y = top[k];
            BlockState old = level.getBlockState(p.set(x, y, z));
            boolean barren = old.is(Blocks.GRAVEL) || old.is(Blocks.SAND) || old.is(BlockTags.BASE_STONE_OVERWORLD)
                    || old.is(Blocks.COBBLESTONE);
            float r = PatternedGround.hash2(seed, x, z, 0x5707E);
            BlockState put = switch (code) {
                case PatternedGround.STONE -> r < 0.45f ? Blocks.GRAVEL.defaultBlockState()
                        : r < 0.75f ? Blocks.COBBLESTONE.defaultBlockState()
                        : r < 0.9f ? Blocks.STONE.defaultBlockState() : Blocks.ANDESITE.defaultBlockState();
                case PatternedGround.FINE -> r < 0.8f ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.DIRT.defaultBlockState();
                case PatternedGround.TROUGH -> barren ? Blocks.GRAVEL.defaultBlockState()
                        : r < 0.75f ? Blocks.MUD.defaultBlockState() : Blocks.MUDDY_MANGROVE_ROOTS.defaultBlockState();
                case PatternedGround.RIM -> barren ? null : Blocks.PODZOL.defaultBlockState();
                case PatternedGround.POND -> pondFits(k, top, ground, plan) ? Blocks.WATER.defaultBlockState() : null;
                default -> null;
            };
            if (put == null) continue;
            if (code == PatternedGround.TROUGH && mpb <= 1.2 && level.getBlockState(p.set(x, y + 1, z)).isAir()) {
                // at a metre a block or finer the trough (0.3-1 m deep) is a block deep
                level.setBlock(p.set(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                y--;
            }
            level.setBlock(p.set(x, y, z), put, 2);
            if (code == PatternedGround.POND) level.setBlock(p.set(x, y - 1, z), Blocks.MUD.defaultBlockState(), 2);
            placed = true;
        }
        return placed;
    }

    /** A polygon pond holds where the four neighbours are ground at least as high (inside the chunk). */
    private static boolean pondFits(int k, int[] top, boolean[] ground, byte[] plan) {
        // (a neighbour may be a pond itself: water beside water at the same level holds too)
        int dx = k & 15, dz = k >> 4;
        if (dx == 0 || dz == 0 || dx == 15 || dz == 15) return false;
        for (int n : new int[]{k - 1, k + 1, k - 16, k + 16}) {
            if (!ground[n] || top[n] < top[k]) return false;
        }
        return true;
    }

    private static boolean isGround(BlockState s) {
        // (this version's "dirt" tag holds no grass, podzol, moss or mud: "substrate_overworld" does)
        return s.is(BlockTags.SUBSTRATE_OVERWORLD) || s.is(Blocks.GRAVEL)
                || s.is(Blocks.STONE) || s.is(Blocks.ANDESITE) || s.is(Blocks.TUFF) || s.is(Blocks.DIORITE)
                || s.is(Blocks.GRANITE) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.CLAY)
                || s.is(Blocks.SAND);
    }

    // ---- peat bogs ------------------------------------------------------------------------------------------

    private static boolean bogs(WorldGenLevel level, ColdTerrain t, int cx, int cz) {
        boolean any = false;
        for (int j = 0; j < 4 && !any; j++) {
            for (int i = 0; i < 4 && !any; i++) {
                TDBiome b = t.biome(cx + 4 * i + 2, cz + 4 * j + 2);
                any = b == TDBiome.PEAT_BOG || b == TDBiome.STRING_BOG || b == TDBiome.BLACK_SPRUCE_MUSKEG;
            }
        }
        if (!any) return false;
        double mpb = t.metresPerBlock();
        long seed = t.seed();
        PatternedGround.Slopes slopes = PatternedGround.slopes(t, cx, cz);
        byte[] people = away(cx, cz);
        // the final surface of the chunk and a ring of neighbours, as pure functions (tile ground + dome)
        int S = 18;
        int[] fin = new int[S * S];
        byte[] code = new byte[S * S];
        PeatBog.Column c = new PeatBog.Column();
        float[] f = new float[3];
        for (int j = 0; j < S; j++) {
            for (int i = 0; i < S; i++) {
                int x = cx + i - 1, z = cz + j - 1;
                PeatBog.column(t, x, z, c);
                float hm = t.heightM(x, z);
                int base = Float.isNaN(hm) ? Integer.MIN_VALUE : HeightConverter.convertToMinecraftHeight((short) hm) - 1;
                int near = away(people, i - 1, j - 1), raise = c.type == PeatBog.RAISED ? rise((int) Math.round(c.h / mpb), near) : 0;
                fin[j * S + i] = base == Integer.MIN_VALUE ? base : base + raise;
                slopes.at(Math.max(cx, Math.min(cx + 15, x)), Math.max(cz, Math.min(cz + 15, z)), f);
                byte s = PeatBog.surface(t, x, z, c, f[0], f[1], f[2]);
                // what people use is drained, and no pool lies at its very edge
                code[j * S + i] = near == 0 ? PeatBog.NONE : near <= 2 && s == PeatBog.POOL ? PeatBog.HOLLOW : s;
            }
        }
        // the chunk's own columns: the actual ground (the tile may differ by the relief detail) plus the dome
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int[] act = fin.clone();
        boolean[] ok = new boolean[S * S];
        int[] raiseOf = new int[S * S];
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz, o = (dz + 1) * S + dx + 1;
                int y = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
                BlockState old = level.getBlockState(p.set(x, y, z));
                ok[o] = isGround(old)
                        && level.getBlockState(p.set(x, y + 1, z)).getFluidState().isEmpty();
                PeatBog.column(t, x, z, c);
                raiseOf[o] = c.type == PeatBog.RAISED && code[o] != PeatBog.NONE ? rise((int) Math.round(c.h / mpb), away(people, dx, dz)) : 0;
                act[o] = y + raiseOf[o];
            }
        }
        boolean placed = false;
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz, o = (dz + 1) * S + dx + 1;
                byte s = code[o];
                if (s == PeatBog.NONE || !ok[o]) continue;
                int y = act[o] - raiseOf[o];
                for (int k = 1; k <= raiseOf[o]; k++) level.setBlock(p.set(x, y + k, z), Blocks.MUD.defaultBlockState(), 2);
                y += raiseOf[o];
                boolean pool = s == PeatBog.POOL && poolHolds(act, fin, ok, o, S, dx, dz);
                BlockState put = switch (s) {
                    case PeatBog.POOL -> pool ? Blocks.WATER.defaultBlockState() : Blocks.MUD.defaultBlockState();
                    case PeatBog.HOLLOW -> Blocks.MUD.defaultBlockState();
                    case PeatBog.LAWN -> Blocks.MOSS_BLOCK.defaultBlockState();
                    case PeatBog.HUMMOCK, PeatBog.RAND -> Blocks.PODZOL.defaultBlockState();
                    default -> null;
                };
                if (put == null) continue;
                level.setBlock(p.set(x, y, z), put, 2);
                if (pool) level.setBlock(p.set(x, y - 1, z), Blocks.MUD.defaultBlockState(), 2);
                placed = true;
                // sparse stunted spruce on the drier rand and hummocks
                PeatBog.column(t, x, z, c);
                float chance = s == PeatBog.RAND ? 0.03f : s == PeatBog.HUMMOCK ? (c.type == PeatBog.RAISED ? 0.004f : 0.01f) : 0f;
                if (chance > 0f && dx >= 1 && dx <= 14 && dz >= 1 && dz <= 14
                        && PatternedGround.hash2(seed, x, z, 0x7EE5) < chance && (people == null || !SettlementVeto.vetoed(x, z, true)) && (level instanceof net.minecraft.server.level.ServerLevel || !CaveWays.trunk(x, z))) {
                    stuntedSpruce(level, p, x, y + 1, z, PatternedGround.hash2(seed, x, z, 0x7EE6));
                }
            }
        }
        return placed;
    }

    /**
     * Water at the column's final surface stays where no neighbour's final surface is lower: the chunk's own
     * columns as built, those beyond its edge from the tiles (pure), offset by this column's own difference
     * between the built and the tile surface.
     */
    private static boolean poolHolds(int[] act, int[] fin, boolean[] ok, int o, int S, int dx, int dz) {
        int shift = fin[o] == Integer.MIN_VALUE ? 0 : act[o] - fin[o];
        int[] nb = {o - 1, o + 1, o - S, o + S};
        boolean[] outside = {dx == 0, dx == 15, dz == 0, dz == 15};
        for (int q = 0; q < 4; q++) {
            int n = nb[q];
            int h;
            if (outside[q]) {
                if (fin[n] == Integer.MIN_VALUE || fin[o] == Integer.MIN_VALUE) return false;
                h = fin[n] + shift;
            } else {
                if (!ok[n]) return false;
                h = act[n];
            }
            if (h < act[o]) return false;
        }
        return true;
    }

    /** A spruce of 2-4 blocks with a thin crown (bog spruce barely grows on nutrient-poor, waterlogged peat). */
    private static void stuntedSpruce(WorldGenLevel level, BlockPos.MutableBlockPos p, int x, int y, int z, float r) {
        int h = 2 + (int) (r * 3);
        for (int k = 0; k < h + 1; k++) if (!level.getBlockState(p.set(x, y + k, z)).isAir()) return;
        BlockState log = Blocks.SPRUCE_LOG.defaultBlockState();
        BlockState leaves = Blocks.SPRUCE_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        for (int k = 0; k < h; k++) level.setBlock(p.set(x, y + k, z), log, 2);
        level.setBlock(p.set(x, y + h, z), leaves, 2);
        for (int k = Math.max(1, h - 2); k < h; k++) {
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                if (level.getBlockState(p.set(x + d[0], y + k, z + d[1])).isAir()) level.setBlock(p, leaves, 2);
            }
        }
    }
}
