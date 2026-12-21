package com.github.xandergos.terraindiffusionmc.worldgen.disturbance;

import com.github.xandergos.terraindiffusionmc.config.TerrainDiffusionConfig;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.pipeline.WorldPipelineModelConfig;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldDisturbance;
import com.github.xandergos.terraindiffusionmc.world.WorldScaleManager;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * Entry points of the disturbance field into decoration: the tree veto (called at the head of
 * {@code TreeFeature.place}) and the sample access shared with {@link DisturbanceFeature}.
 *
 * <p>Trees vetoed while a chunk is decorated are remembered (per thread: a chunk is decorated on one thread)
 * with their trunk block and height, so the feature can leave a snag or a fallen log of the same species and
 * size where each stood.
 */
public final class DisturbanceHooks {
    /** A tree the field removed: origin, trunk height and trunk block. */
    public record Vetoed(int x, int y, int z, int height, BlockState trunk) {
    }

    private static final class VetoLog {
        long chunk = Long.MIN_VALUE;
        final List<Vetoed> trees = new ArrayList<>();
    }

    private static final ThreadLocal<VetoLog> LOG = ThreadLocal.withInitial(VetoLog::new);
    /** Set while the feature places its own young trees and shrubs, which the veto must not touch. */
    static final ThreadLocal<Boolean> EXEMPT = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final long S_TREE = 0x7EE5L;

    private DisturbanceHooks() {
    }

    /** Whether the field removes a tree of this configuration rooted at {@code origin}. */
    public static boolean vetoTree(WorldGenLevel level, ChunkGenerator generator, TreeConfiguration config, BlockPos origin) {
        if (!WorldDisturbance.enabled()) return false;
        if (EXEMPT.get() || !SeaLevelShift.isOurs(generator)) return false;
        DisturbanceField.Sample s = sample(level.getSeed(), origin.getX(), origin.getZ());
        if (s == null || !s.any) return false;
        int c = s.idx(origin.getX(), origin.getZ());
        byte type = s.type[c];
        if (type == DisturbanceField.NONE) return false;
        int base = config.trunkPlacer.getBaseHeight();
        boolean shrub = base <= 3;
        double u = DHash.u(DHash.h(level.getSeed(), S_TREE, origin.getX(), origin.getZ()), 0);
        boolean veto = decide(type, s.age[c], s.sev[c], s.strength[c], shrub, u);
        if (veto && !shrub) {
            VetoLog log = LOG.get();
            long key = chunkKey(origin.getX(), origin.getZ());
            if (log.chunk != key) {
                log.chunk = key;
                log.trees.clear();
            }
            BlockState trunk = config.trunkProvider.getState(level, RandomSource.create(0), origin);
            log.trees.add(new Vetoed(origin.getX(), origin.getY(), origin.getZ(), base + 2, trunk));
        }
        return veto;
    }

    /**
     * Whether the veto would remove a full-sized tree rooted at (x, z) (the same decision as {@link #vetoTree}),
     * for plants by species, which keeps the pre-disturbance trees it knows the veto will turn into snags and logs.
     */
    public static boolean wouldVeto(long seed, int x, int z) {
        if (!WorldDisturbance.enabled()) return false;
        DisturbanceField.Sample s = sample(seed, x, z);
        if (s == null || !s.any) return false;
        int c = s.idx(x, z);
        byte type = s.type[c];
        if (type == DisturbanceField.NONE) return false;
        double u = DHash.u(DHash.h(seed, S_TREE, x, z), 0);
        return decide(type, s.age[c], s.sev[c], s.strength[c], false, u);
    }

    /**
     * Marks the trees this thread places from now on as exempt from the veto (true) or not (false): plants by
     * species grows the young cohort of burns and windthrow gaps itself, knowing the field.
     */
    public static void exempt(boolean on) {
        EXEMPT.set(on ? Boolean.TRUE : Boolean.FALSE);
    }

    /** The veto table (see the design): trees whose trunk base is at most 3 blocks count as shrubs. */
    static boolean decide(byte type, int age, byte sev, int strength, boolean shrub, double u) {
        switch (type) {
            case DisturbanceField.CHUTE:
                return !shrub && (strength >= 50 || u < 0.6);
            case DisturbanceField.FAN:
                return !shrub && u < 0.7;
            case DisturbanceField.BURN:
                if (sev == DisturbanceField.SEV_SURFACE) return shrub && age < 10;
                if (sev == DisturbanceField.SEV_MODERATE) return shrub ? age < 8 : age < 15 ? u < 0.6 : age < 45 && u < 0.3;
                if (shrub) return age < 8;
                if (age < 45) return true;
                // pioneer trees (placed by the feature, or by plants by species as an exempt cohort) take these places
                return age < 80 && u < 0.35;
            case DisturbanceField.SURFACE:
                return shrub && u < 0.6;
            case DisturbanceField.WINDTHROW:
                if (shrub) return false;
                return age < 10 || u < 0.6;
            case DisturbanceField.SCAR:
            case DisturbanceField.SLIDE:
                return shrub ? age < 8 : age < 25;
            case DisturbanceField.DEPOSIT:
                return shrub ? age < 8 : age < 15;
            default:
                return false;
        }
    }

    /** Takes the trees vetoed so far in the chunk at {@code (x0, z0)} (and forgets them). */
    static List<Vetoed> takeVetoed(int x0, int z0) {
        VetoLog log = LOG.get();
        if (log.chunk != chunkKey(x0, z0)) return List.of();
        List<Vetoed> out = new ArrayList<>(log.trees);
        log.trees.clear();
        log.chunk = Long.MIN_VALUE;
        return out;
    }

    private static long chunkKey(int x, int z) {
        return ((long) (x >> 4) << 32) ^ ((z >> 4) & 0xFFFFFFFFL);
    }

    // ------------------------------------------------------------------------------------------------ samples

    /** Metres per block at the current scale. */
    static float mpb() {
        return WorldPipelineModelConfig.nativeResolution() / WorldScaleManager.getCurrentScale();
    }

    /** The field over the chunk holding (x, z), from the world's terrain tiles; null without a provider. */
    public static DisturbanceField.Sample sample(long seed, int x, int z) {
        LocalTerrainProvider p = LocalTerrainProvider.getInstance();
        if (p == null) return null;
        long stamp = LocalTerrainProvider.cacheStamp() * 31 + seed * 17 + WorldDisturbance.version();
        return DisturbanceField.chunk(seed, stamp, x, z, TILES, mpb());
    }

    /** Terrain from the cached tiles (fetched only if a tile was evicted: correct, but slow). */
    static final DisturbanceField.Terrain TILES = (x0, z0, w, hm, biome, water, regional) -> {
        int t = TerrainDiffusionConfig.tileSize();
        LocalTerrainProvider.HeightmapData d = null;
        int dbx = Integer.MIN_VALUE, dbz = Integer.MIN_VALUE;
        for (int j = 0; j < w; j++) for (int i = 0; i < w; i++) {
            int x = x0 + i, z = z0 + j;
            int bx = Math.floorDiv(x, t) * t, bz = Math.floorDiv(z, t) * t;
            if (bx != dbx || bz != dbz) {
                d = LocalTerrainProvider.peekTile(x, z);
                if (d == null) d = LocalTerrainProvider.getInstance().fetchHeightmap(bz, bx, bz + t, bx + t);
                dbx = bx;
                dbz = bz;
            }
            int c = j * w + i, tx = x - bx, tz = z - bz;
            if (d == null || d.heightmap == null) {
                hm[c] = 0;
                water[c] = true;
                regional[c] = Float.NaN;
                continue;
            }
            hm[c] = d.heightmap[tz][tx];
            biome[c] = d.biomeIds != null ? d.biomeIds[tz][tx] : 0;
            boolean wet = d.water != null && d.water[tz][tx] != LocalTerrainProvider.HeightmapData.NO_WATER;
            TDBiome b = TDBiome.byId(biome[c]);
            water[c] = wet || (b != null && b.ocean) || hm[c] <= 0;
            regional[c] = d.regional != null ? d.regional[tz][tx] : Float.NaN;
        }
    };
}
