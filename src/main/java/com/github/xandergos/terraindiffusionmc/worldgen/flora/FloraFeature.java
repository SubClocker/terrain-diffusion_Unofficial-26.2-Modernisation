package com.github.xandergos.terraindiffusionmc.worldgen.flora;

import com.github.xandergos.terraindiffusionmc.pipeline.BiomeClassifier;
import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.world.ExactPlaces;
import com.github.xandergos.terraindiffusionmc.world.HeightConverter;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldDisturbance;
import com.github.xandergos.terraindiffusionmc.world.WorldDeadwood;
import com.github.xandergos.terraindiffusionmc.world.WorldFlora;
import com.github.xandergos.terraindiffusionmc.worldgen.CoastVeto;
import com.github.xandergos.terraindiffusionmc.worldgen.SurfacePoolsFeature;
import com.github.xandergos.terraindiffusionmc.worldgen.TDBiome;
import com.github.xandergos.terraindiffusionmc.worldgen.cave.CaveWays;
import com.github.xandergos.terraindiffusionmc.worldgen.wetland.PeatBog;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceField;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.DisturbanceHooks;
import com.github.xandergos.terraindiffusionmc.worldgen.disturbance.WindField;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Axis;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Form;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Layer;
import com.github.xandergos.terraindiffusionmc.worldgen.flora.FloraCatalogue.Species;
import com.github.xandergos.terraindiffusionmc.trees.Hangings;
import com.github.xandergos.terraindiffusionmc.trees.LivingTreePlacer;
import com.github.xandergos.terraindiffusionmc.trees.LivingTrees;
import com.github.xandergos.terraindiffusionmc.trees.TreeLife;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingBlocks;
import com.github.xandergos.terraindiffusionmc.village.SettlementVeto;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.Neighbours;
import com.github.xandergos.terraindiffusionmc.trees.core.TreeForm;
import com.github.xandergos.terraindiffusionmc.worldgen.rock.RockCountry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.feature.BambooFeature;
import net.minecraft.world.level.levelgen.feature.configurations.ProbabilityFeatureConfiguration;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.trunkplacers.DarkOakTrunkPlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plants by species (flora version 1, {@link WorldFlora}): every tree, shrub, ground plant, standing dead tree
 * and fallen log of a chunk, chosen from the climate of each column rather than from the biome's lists.
 *
 * <p>Runs once per chunk, just before {@code freeze_top_layer} ({@code PlacedFeatureFloraMixin}); it has no placed
 * feature of its own, so no biome's feature list and no feature index changes, and worlds made before never get
 * here.
 *
 * <p>The model, after the design of task #80:
 * <ul>
 *   <li>Each species has trapezoid envelopes on the column's climate and site ({@link FloraFields}). The axes that
 *   limit how dense a stand can be (water balance, warmth of the growing season, frost, waterlogging, salt, slope)
 *   give the cover suitability; all axes together give the competitive suitability.</li>
 *   <li>Canopy cover = the best species' cover × a steep sigmoid of its cover suitability, so forests stay closed
 *   until the climate fails and then open over a short distance; site multipliers from the few biomes that encode
 *   disturbance or substrate (avalanche tracks, meadows, salt flats, scree, glaciers...) only scale cover.</li>
 *   <li>Trees stand on world-anchored grids with bounded jitter (emergent 12, canopy 5, understory and shrubs 3
 *   blocks), so trunks keep their spacing without any thinning, and every decision is a pure function of the seed,
 *   the cell and the terrain tiles: identical from every chunk that sees the cell, so crowns and light agree across
 *   chunk borders.</li>
 *   <li>Clumps and clearings come from two noises; open woodland clumps more than closed forest. Which species wins
 *   a cell is a lottery weighted by suitability^2.5 and a per-species stand noise (about 70 blocks), so species
 *   change gradually across the climate, in stands rather than salt and pepper.</li>
 *   <li>Age and form: old big trees on good sites, young trees in gaps and at the edges, stunted or krummholz forms
 *   near the cold limit, standing dead trees where the species is stressed or fire has passed.</li>
 *   <li>Understory trees and shrubs by shade tolerance under the expected canopy; ground plants per column by the
 *   exact light under the crowns placed in and around the chunk; flowers in drifts; nothing green on snowy ground;
 *   fallen logs by canopy cover; pondweed and lily pads in still fresh water.</li>
 * </ul>
 *
 * <p>Reads blocks and biomes only inside the chunk (the ground under its own columns) and writes like any tree
 * feature; all state is per call, so chunks may be decorated on any thread in any order.
 */
public final class FloraFeature {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc");
    private static final String NS = "terrain-diffusion-mc";

    /** Trunks this far outside the chunk still shade it (the widest crown). */
    private static final int DM = 5;
    /** The same in worlds with living trees, whose crowns are wider. */
    private static final int DM_LIVING = Neighbours.REACH;
    /** Trunks closer than this share of the two crown radii compete: the smaller tree is not grown. */
    private static final float THIN = 0.6f;
    /**
     * The steepest ground a tree stands on: the height range of the ground over the 7 x 7 columns round the trunk
     * (4 blocks: a mean slope of about two in three). Large shrubs take one block more, wide trunks one less.
     */
    private static final int MAX_RELIEF = 4;
    /** Warmest-month mean (C) below which only stunted trees grow, whatever the biome (the tree line is at 10). */
    private static final float TREELINE_STUNT = 10.8f;

    /**
     * Set while this thread grows one of the woody plants: vanilla tree placement then skips its pass that updates
     * the shapes of the blocks round the finished tree (TreeFeatureEdgeMixin). That pass costs about a third of a
     * tree and changes nothing on fresh ground: plants and soil keep their shape next to leaves, and the leaves of
     * a neighbouring tree keep the distance their own logs gave them. Only flora worlds reach it.
     */
    private static final ThreadLocal<boolean[]> GROWING = ThreadLocal.withInitial(() -> new boolean[1]);

    /** True while this thread places a flora tree (see {@link #GROWING}). */
    public static boolean growingTree() {
        return GROWING.get()[0];
    }
    /**
     * Grid spacing and jitter bound per woody grid. Emergents keep a bounded jitter (at least 4 blocks apart); the
     * canopy, understory and shrub grids are stratified (one candidate anywhere in each cell, {@code -1}), so trunks
     * stand irregularly, sometimes side by side, never on a lattice.
     */
    private static final int GE = 12, JE = 4, GC = 4, JC = -1, GU = 3, JU = -1;
    private static final int NO_GROUND = Integer.MIN_VALUE;
    private static final int L_E = 1, L_C = 2, L_U = 3, L_S = 4, L_F = 5, L_G = 6, L_D = 7, L_A = 8;

    private static final FastNoiseLite CLUMP = noise(0x51F7, 1f / 18f), STAND = noise(0x2B67, 1f / 70f),
            DRIFT = noise(0x6C2D, 1f / 11f), HUMMOCK = noise(0x3A91, 1f / 6f);
    /** They bring the mean of the drifts of flowers and of the thickets of clonal plants to 1, so that the shares hold. */
    static final float DRIFTED = 1f / 0.435f, CLUMPED = 1f / 0.568f;
    /** How closed a carpet of moss, lichen or litter is inside its patches. */
    private static final float CLOSED = 0.94f;
    /** Depth up to which the border of a patch of lichen is made of tufts. */
    private static final float RIM = 0.35f;
    /** Shares of bare peat mud and of open water on a sloping mire. */
    private static final float BARE_PEAT = 0.045f, PUDDLE = 0.035f;

    /** Ranks of the values that carpets and hollows are laid out by: sorted samples of {@link Run#matValue}, even and uneven ground. */
    private static final float[] EVEN = ranks(0f), UNEVEN = ranks(1f);

    /** What a carpet's patches follow: patches some blocks wide, a finer noise that frays their borders, and the tops (1) or hollows (-1). */
    private static float matValue(double x, double z, float shift, float side, float top) {
        return matValue(DRIFT.at(x + shift, z - shift),
                HUMMOCK.at(ExactPlaces.of(1.7f * x) - shift, ExactPlaces.of(1.7f * z) + shift), side, top);
    }

    private static float matValue(float drift, float fray, float side, float top) {
        float v = drift + 0.25f * fray;
        return side == 0f ? v : 0.5f * v + side * top;
    }

    private static float[] ranks(float side) {
        float[] all = new float[4096], r = new float[257];
        for (int i = 0; i < all.length; i++) {
            float x = 37.3f * (i & 63), z = 41.9f * (i >> 6);
            all[i] = matValue(DRIFT.GetNoise(x + 97f, z - 97f), HUMMOCK.GetNoise(1.7f * x - 97f, 1.7f * z + 97f), side, HUMMOCK.GetNoise(x, z));
        }
        java.util.Arrays.sort(all);
        for (int i = 0; i <= 256; i++) r[i] = all[Math.min(4095, i * 16)];
        return r;
    }

    /** Share of the land with a lower value. */
    private static float below(float[] sorted, float v) {
        int i = java.util.Arrays.binarySearch(sorted, v);
        return Math.min(1f, (i < 0 ? -i - 1 : i) / 256f);
    }

    // stand development (see {@link Run#finish}): development age (years at a good site) below which trees are
    // young, and from which old-growth forms appear
    private static final float DEV_SMALL = 30f, DEV_OLD = 150f;
    /** Relative light under a closed canopy (Canham et al. 1990: about 1-5 % of full sun). */
    private static final float L_UNDER = 0.05f;
    /** Years over which the canopy of a gap or burn cohort is replaced by trees that grew up in its shade. */
    private static final float GENERATION = 120f;
    /** Stand kinds: the youngest event of a column was a canopy gap (or none), a stand-replacing fire, a windthrow. */
    private static final byte K_GAP = 0, K_BURN = 1, K_WIND = 2;
    /** Pre-disturbance trees are kept (as remnants the veto turns into snags and logs) this long after a burn / windthrow. */
    private static final int PRE_BURN = 40, PRE_WIND = 30;

    private FloraFeature() {
    }

    private static final boolean DBG = Boolean.getBoolean("td.flora.debug");
    private static final java.util.concurrent.atomic.AtomicInteger GROW_ERRORS = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicLong[] PROF = {new java.util.concurrent.atomic.AtomicLong(),
            new java.util.concurrent.atomic.AtomicLong(), new java.util.concurrent.atomic.AtomicLong(),
            new java.util.concurrent.atomic.AtomicLong(), new java.util.concurrent.atomic.AtomicLong()};
    private static final java.util.concurrent.atomic.DoubleAdder[] CLIM = {new java.util.concurrent.atomic.DoubleAdder(),
            new java.util.concurrent.atomic.DoubleAdder(), new java.util.concurrent.atomic.DoubleAdder(),
            new java.util.concurrent.atomic.DoubleAdder(), new java.util.concurrent.atomic.DoubleAdder(),
            new java.util.concurrent.atomic.DoubleAdder(), new java.util.concurrent.atomic.DoubleAdder()};
    private static final java.util.concurrent.atomic.AtomicLong PROF_N = new java.util.concurrent.atomic.AtomicLong();
    /** Debug: placement time and count per woody layer (E, C, U, S), and ground sub-steps (scan, snow, field, plant). */
    private static final java.util.concurrent.atomic.AtomicLongArray PL = new java.util.concurrent.atomic.AtomicLongArray(16);
    private static final Map<String, java.util.concurrent.atomic.AtomicLongArray> FORMT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Map<String, java.util.concurrent.atomic.AtomicLong> WHY = new java.util.concurrent.ConcurrentHashMap<>();
    /** Debug: what was planted where (columns, woody plants, field plants per biome); see {@link #debugTable()}. */
    private static final Map<String, java.util.concurrent.atomic.AtomicLong> TAB = new java.util.concurrent.ConcurrentHashMap<>();

    /** Counts of living and dead trees by biome ({@code -Dtd.flora.count=true}). */
    private static final boolean COUNT = DBG || Boolean.getBoolean("td.flora.count");

    private static void tab(String key) {
        TAB.computeIfAbsent(key, q -> new java.util.concurrent.atomic.AtomicLong()).incrementAndGet();
    }

    /** Debug: how much each plant should cover where the list, the light and its range are all counted, in thousandths of a column. */
    private static void wanted(TDBiome b, List<Species> list, float[] w, float total, float share) {
        for (int i = 0; i < list.size(); i++) {
            if (w[i] > 0f) TAB.computeIfAbsent("want|" + b + "|" + list.get(i).id, q -> new java.util.concurrent.atomic.AtomicLong()).addAndGet(Math.round(1000 * share * w[i] / total));
        }
    }

    /**
     * Debug ({@code -Dtd.flora.debug=true}): counts since the last call, then cleared. Keys: {@code col|biome}
     * columns seen, {@code W|biome|layer|species|form|trunk|ground|range} woody plants grown (trunk 1 or 2 blocks
     * wide, the ground class under the trunk, the height range of the ground round it), {@code F|biome|species|block}
     * field and ground plants, {@code want|biome|species} what they should cover.
     */
    public static Map<String, Long> debugTable() {
        Map<String, Long> out = new java.util.TreeMap<>();
        TAB.forEach((k, v) -> out.put(k, v.getAndSet(0)));
        return out;
    }

    private static FastNoiseLite noise(int seed, float frequency) {
        FastNoiseLite f = new FastNoiseLite(seed);
        f.SetNoiseType(FastNoiseLite.NoiseType.OpenSimplex2);
        f.SetFrequency(frequency);
        return f;
    }

    /** Places the vegetation of the chunk holding {@code origin}. */
    public static boolean placeChunk(WorldGenLevel level, ChunkGenerator generator, BlockPos origin) {
        if (!WorldFlora.enabled() || !SeaLevelShift.isOurs(generator)) return false;
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        if (provider == null) return false;
        FloraCatalogue cat = FloraCatalogue.get();
        if (cat.all.isEmpty()) return false;
        int cx = origin.getX() & ~15, cz = origin.getZ() & ~15;
        try {
            long t0 = DBG ? System.nanoTime() : 0L;
            FloraFields f = new FloraFields(provider, cx, cz);
            if (!f.ok) return false;
            if (DBG) PROF[0].addAndGet(System.nanoTime() - t0);
            boolean r = new Run(level, generator, cat, f, cx, cz).run();
            if (DBG && PROF_N.incrementAndGet() % 100 == 0) {
                LOG.info("FLORAPROF n {} fields {} decide {} trees {} dead {} ground {} (ms/chunk)", PROF_N.get(),
                        PROF[0].get() / 1e6 / PROF_N.get(), PROF[1].get() / 1e6 / PROF_N.get(), PROF[2].get() / 1e6 / PROF_N.get(),
                        PROF[3].get() / 1e6 / PROF_N.get(), PROF[4].get() / 1e6 / PROF_N.get());
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= 4; i++) sb.append(" L").append(i).append(' ').append(PL.get(i) / 1e6 / PROF_N.get()).append("ms/").append(PL.get(i + 4) / (double) PROF_N.get());
                LOG.info("FLORAPROF2{} ok {}", sb, PL.get(9) / (double) PROF_N.get());
                StringBuilder fb = new StringBuilder();
                new java.util.TreeMap<>(FORMT).forEach((k, v) -> fb.append(String.format(java.util.Locale.ROOT, " %s=%.3fms/%.2f", k, v.get(0) / 1e6 / PROF_N.get(), v.get(1) / (double) PROF_N.get())));
                LOG.info("FLORAFORMS{}", fb);
                StringBuilder wb = new StringBuilder();
                new java.util.TreeMap<>(WHY).forEach((k, v) -> wb.append(' ').append(k).append('=').append(v.get()));
                LOG.info("FLORAWHY{}", wb);
                double n = PROF_N.get();
                LOG.info(String.format(java.util.Locale.ROOT, "FLORACLIM cover %.3f dry %.2f pCv %.1f wet %.2f tStd %.1f t %.1f p %.0f",
                        CLIM[0].sum() / n, CLIM[1].sum() / n, CLIM[2].sum() / n, CLIM[3].sum() / n, CLIM[4].sum() / n, CLIM[5].sum() / n, CLIM[6].sum() / n));
            }
            return r;
        } catch (RuntimeException e) {
            LOG.error("Terrain Diffusion: plants by species failed in chunk {} {}", cx >> 4, cz >> 4, e);
            return false;
        }
    }

    /**
     * Measurement hook (no world): the woody plants decided for the chunk at (cx, cz), without placing them. One
     * row per plant rooted in the chunk: x, z, layer, species index, form class (0 cold, 1 small, 2 mature, 3 old),
     * crown radius, snag, dead (pre-disturbance remnant), exempt (young cohort), stand age, thinned; then one row
     * per column of the chunk: -1, x, z, stand age, stand kind, establishment light.
     */
    static List<float[]> decideOnly(long seed, FloraFields f, int cx, int cz) {
        Run run = new Run(null, null, seed, null, FloraCatalogue.get(), f, cx, cz);
        run.decideWoody();
        List<float[]> out = new ArrayList<>();
        for (Tree t : run.trees) {
            if (t.x < cx || t.x >= cx + 16 || t.z < cz || t.z >= cz + 16) continue;
            Species s = t.sp;
            int cls = t.cls;
            out.add(new float[]{t.x, t.z, t.layer, s.index, cls, t.radius, t.snag ? 1 : 0, t.dead ? 1 : 0,
                    t.exempt ? 1 : 0, t.age, run.thinned(t) ? 1 : 0});
        }
        for (int z = cz; z < cz + 16; z++) {
            for (int x = cx; x < cx + 16; x++) {
                int k = run.stand(x, z);
                out.add(new float[]{-1, x, z, run.sAge[k], run.sKind[k], run.sLight[k]});
            }
        }
        return out;
    }

    /**
     * The trunks (x, z) of the trees that will stand in a chunk nobody has made yet, shrubs left out; null in worlds without
     * plants by species. Asks for the terrain there as the chunk itself would.
     */
    public static List<int[]> trunks(LocalTerrainProvider provider, long seed, int chunkX, int chunkZ) {
        if (!WorldFlora.enabled() || FloraCatalogue.get().all.isEmpty()) return null;
        int cx = chunkX << 4, cz = chunkZ << 4;
        FloraFields f = new FloraFields(provider, cx, cz);
        if (!f.ok) return null;
        Run run = new Run(null, null, seed, null, FloraCatalogue.get(), f, cx, cz);
        run.decideWoody();
        List<int[]> out = new ArrayList<>();
        for (Tree t : run.trees) {
            if (t.layer != L_S && t.x >= cx && t.x < cx + 16 && t.z >= cz && t.z < cz + 16 && !run.thinned(t)) out.add(new int[]{t.x, t.z});
        }
        return out;
    }

    // ---------------------------------------------------------------------------------------------
    // questions about single places, for planted trees

    /**
     * How well a place suits a species, 0..1: the poorest of its climate and site envelopes. {@code worst} is that
     * axis, {@code low} whether the place lies under (colder, drier...) or over what the species bears.
     */
    public record Fit(float value, Axis worst, boolean low) {
    }

    /** The fields at a place if the terrain there is at hand; null otherwise, and in other worlds. Never waits. */
    private static FloraFields known(int x, int z) {
        LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
        if (provider == null) return null;
        for (int dz = -24; dz <= 24; dz += 24) {
            for (int dx = -24; dx <= 24; dx += 24) if (LocalTerrainProvider.peekTile(x + dx, z + dz) == null) return null;
        }
        return FloraFields.at(provider, x, z);
    }

    /**
     * The fit of a place; null where the land's climate is not known. Where the terrain is not at hand the yearly
     * means of the climate map answer ({@code climate}: annual mean, precipitation, half range of the seasons; may
     * be null).
     */
    public static Fit fit(Species s, int x, int z, float[] climate) {
        FloraFields f = known(x, z);
        if (f == null && climate == null) return null;
        int k = f == null ? 0 : f.k(x, z);
        float best = 1f;
        Axis worst = null;
        boolean low = false;
        for (Axis a : Axis.values()) {
            // steps of the ground, height and distance to the sea stand for the climate there, which counts already
            if (a == Axis.SLOPE || a == Axis.ELEV || a == Axis.COAST) continue;
            float[] t = s.env(a);
            if (t == null) continue;
            if (f == null && (a == Axis.W || a == Axis.SAL || a == Axis.PCV)) continue;
            float v = f == null ? switch (a) {
                case DRY -> climate[1] / (20f * Math.max(climate[0], 0f) + 140f) + 0.3f * s.phi;
                case TMAX -> climate[0] + climate[2];
                case TMIN -> climate[0] - climate[2];
                case T -> climate[0];
                case P -> climate[1];
                default -> climate[2] / 1.414f;
            } : switch (a) {
                case DRY -> f.dry[k] + 1.5f * s.phi * f.w[k];
                case TMAX -> f.tMax[k];
                case TMIN -> f.tMin[k];
                case W -> f.w[k];
                case SAL -> f.sal[k];
                case T -> f.t[k];
                case P -> Math.max(f.p[k], s.riparian ? 2000f * f.w[k] : 0f);
                case PCV -> f.pCv[k];
                default -> f.tStd[k];
            };
            float q = trap(t, v);
            if (a == Axis.PCV || a == Axis.TSTD) q = 0.5f + 0.5f * q;   // rhythm of the year: a nuisance, no bar
            if (q < best) {
                best = q;
                worst = a;
                float b = Float.isNaN(t[1]) ? Float.NEGATIVE_INFINITY : t[1];
                low = v < b;
            }
        }
        return new Fit(best, worst, low);
    }

    /**
     * Share of its full height that a tree reaches by the warmth of the growing season and by the air its roots get.
     * Warmth: the sum of the daily means over 5 C, from the year's sine wave (trees reach the tree line at about 300
     * to 350 day degrees and their full height from about 1,200 on: site indices of northern forests). Air: trees of dry
     * land stay low on ground that stands wet (pines and birches on bogs 3 to 6 m); those of swamps do not mind.
     */
    private static float reach(Species s, FloraFields f, int k) {
        float t = f.t[k] - 5f, a = 1.414f * f.tStd[k], sum;
        if (t >= a) sum = 365f * t;
        else if (t <= -a) sum = 0f;
        else {
            double h = Math.acos(-t / a);   // half the season, as an angle
            sum = (float) (365 / Math.PI * (t * h + a * Math.sin(h)));
        }
        float warm = clamp((float) Math.pow(sum / 1200f, 0.7), 0.3f, 1f);
        float[] w = s.env(Axis.W);
        boolean swamp = s.maxWater > 0 || w != null && !Float.isNaN(w[1]);
        return swamp ? warm : warm * (1f - 0.6f * smooth(0.55f, 0.8f, f.w[k]));
    }

    /** The same for a tree that is planted or comes up by itself; 1 where the climate is not known, and for forms that are low by nature. */
    public static float reach(String species, TreeForm form, int x, int z) {
        Species s = FloraCatalogue.get().byId(species);
        FloraFields f = s == null || s.layer == Layer.S ? null : known(x, z);
        if (f == null) return 1f;
        for (Form c : s.cold) if (living(c) == form) return 1f;
        return reach(s, f, f.k(x, z));
    }

    /**
     * The woody species that would most likely stand at a place among those {@code of} accepts: by the biome's own
     * list and the climate; null if none could.
     */
    public static Species likely(java.util.function.Predicate<Species> of, int x, int z, float u) {
        FloraCatalogue cat = FloraCatalogue.get();
        FloraFields f = known(x, z);
        FloraZones zones = FloraZones.get();
        double total = 0;
        double[] w = new double[cat.all.size()];
        int k = f == null ? 0 : f.k(x, z);
        for (Species s : cat.all) {
            if (s.layer == Layer.F || s.layer == Layer.G || s.planted || !of.test(s)) continue;
            double v = 0.0001 * s.weight;
            if (f != null) {
                Fit fit = fit(s, x, z, null);
                float zw = Math.max(zones.allow[f.zoneA[k]][s.index], zones.allow[f.zoneB[k]][s.index]);
                v += s.weight * s.cover * (0.02 + zw) * Math.pow(Math.max(0.01f, fit.value), 2.5);
            }
            w[s.index] = v;
            total += v;
        }
        double t = u * total;
        for (Species s : cat.all) {
            t -= w[s.index];
            if (t < 0 && w[s.index] > 0) return s;
        }
        return null;
    }

    /** Grows the usual block tree of a species at a place (worlds without living trees); false if it does not fit. */
    public static boolean placeClassic(net.minecraft.server.level.ServerLevel level, Species s, BlockPos pos, RandomSource random) {
        Resolved r = resolve(level.registryAccess(), FloraCatalogue.get());
        Form[] forms = s.mature.length > 0 ? s.mature : s.small;
        if (forms.length == 0) return false;
        for (int i = 0; i < 3; i++) {
            Placer p = r.forms.get(forms[random.nextInt(forms.length)]);
            // the configured tree itself: the placement rules of the wild do not bind a planted one
            ConfiguredFeature<?, ?> cf = p == null ? null : p.placed != null ? p.placed.feature().value() : p.configured;
            if (cf != null && cf.place(level, level.getChunkSource().getGenerator(), random, pos)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------
    // what the forms and blocks of the catalogue resolve to, per registry

    /** A tree, shrub or plant that can be placed: a placed feature (with its soil filter) or a configured one. */
    private record Placer(PlacedFeature placed, ConfiguredFeature<?, ?> configured, boolean squareTrunk, boolean wideTrunk, boolean forkTrunk, boolean bendTrunk) {
        Placer(PlacedFeature placed, ConfiguredFeature<?, ?> configured) {
            this(placed, configured, squareTrunk(placed != null ? placed.feature().value() : configured),
                    wideTrunk(placed != null ? placed.feature().value() : configured),
                    (placed != null ? placed.feature().value() : configured) instanceof ConfiguredFeature<?, ?> cf
                            && cf.config() instanceof TreeConfiguration tc
                            && tc.trunkPlacer instanceof net.minecraft.world.level.levelgen.feature.trunkplacers.ForkingTrunkPlacer,
                    (placed != null ? placed.feature().value() : configured) instanceof ConfiguredFeature<?, ?> cf2
                            && cf2.config() instanceof TreeConfiguration tc2
                            && tc2.trunkPlacer instanceof net.minecraft.world.level.levelgen.feature.trunkplacers.BendingTrunkPlacer);
        }

        /** Trunks two blocks wide (dark-oak style and the giant conifers, kapok, baobab). */
        private static boolean wideTrunk(ConfiguredFeature<?, ?> cf) {
            return cf != null && cf.config() instanceof TreeConfiguration tc && (tc.trunkPlacer instanceof DarkOakTrunkPlacer
                    || tc.trunkPlacer instanceof net.minecraft.world.level.levelgen.feature.trunkplacers.GiantTrunkPlacer);
        }

        /** Dark-oak-style 2x2 trunks only grow a layer where the corner block is air or leaves (vanilla rule). */
        private static boolean squareTrunk(ConfiguredFeature<?, ?> cf) {
            return cf != null && cf.config() instanceof TreeConfiguration tc && tc.trunkPlacer instanceof DarkOakTrunkPlacer;
        }

        boolean place(WorldGenLevel level, ChunkGenerator gen, RandomSource r, BlockPos p) {
            return placed != null ? placed.place(level, gen, r, p) : configured.place(level, gen, r, p);
        }
    }

    private record Resolved(Registry<PlacedFeature> registry, Map<Form, Placer> forms, Map<String, Placer> configured) {
    }

    private static volatile Resolved resolved;
    private static final Map<String, BlockState> BLOCKS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final BlockState NONE = Blocks.AIR.defaultBlockState();

    /**
     * Loads the species table and resolves its features when a world with plants by species starts, so the first
     * chunks do not pay for it.
     */
    public static void prepare(net.minecraft.core.RegistryAccess access) {
        try {
            FloraCatalogue cat = FloraCatalogue.get();
            if (!cat.all.isEmpty()) resolve(access, cat);
            FloraGate.prepare(access);
        } catch (RuntimeException e) {
            LOG.warn("Terrain Diffusion: plants by species: could not prepare the species table", e);
        }
    }

    private static Resolved resolve(WorldGenLevel level, FloraCatalogue cat) {
        return resolve(level.registryAccess(), cat);
    }

    private static Resolved resolve(net.minecraft.core.RegistryAccess access, FloraCatalogue cat) {
        Registry<PlacedFeature> reg = access.lookupOrThrow(Registries.PLACED_FEATURE);
        Resolved r = resolved;
        if (r != null && r.registry == reg) return r;
        synchronized (FloraFeature.class) {
            r = resolved;
            if (r != null && r.registry == reg) return r;
            Registry<ConfiguredFeature<?, ?>> cfs = access.lookupOrThrow(Registries.CONFIGURED_FEATURE);
            Map<Form, Placer> forms = new IdentityHashMap<>();
            Map<String, Placer> conf = new java.util.HashMap<>();
            List<String> missing = new ArrayList<>();
            for (Species s : cat.all) {
                for (Form[] fs : new Form[][]{s.cold, s.small, s.mature, s.old}) {
                    for (Form fm : fs) {
                        if (forms.containsKey(fm) || s.living) continue;
                        Placer p = placer(fm.id(), reg, cfs);
                        if (p == null) missing.add(fm.id());
                        else forms.put(fm, p);
                    }
                }
                for (FloraCatalogue.Block b : s.blocks) {
                    if (b.id().startsWith("cf:") && !conf.containsKey(b.id())) {
                        Placer p = placer(b.id(), reg, cfs);
                        if (p == null) missing.add(b.id());
                        else conf.put(b.id(), p);
                    }
                }
            }
            for (String extra : new String[]{"snag", "cf:minecraft:fallen_oak_tree", "cf:minecraft:fallen_spruce_tree",
                    "cf:minecraft:fallen_birch_tree", "cf:minecraft:fallen_jungle_tree"}) {
                Placer p = placer(extra, reg, cfs);
                if (p == null) missing.add(extra);
                else conf.put(extra, p);
            }
            if (!missing.isEmpty()) LOG.warn("Terrain Diffusion: plants by species: unknown features {}", missing);
            r = new Resolved(reg, forms, conf);
            resolved = r;
            return r;
        }
    }

    private static Placer placer(String id, Registry<PlacedFeature> reg, Registry<ConfiguredFeature<?, ?>> cfs) {
        if (id.startsWith("cf:")) {
            String n = id.substring(3);
            Identifier key = n.contains(":") ? Identifier.parse(n) : Identifier.fromNamespaceAndPath(NS, n);
            ConfiguredFeature<?, ?> cf = cfs.getValue(key);
            return cf == null ? null : new Placer(null, cf);
        }
        Identifier key = id.contains(":") ? Identifier.parse(id) : Identifier.fromNamespaceAndPath(NS, "tree/" + id);
        PlacedFeature pf = reg.getValue(key);
        return pf == null ? null : new Placer(pf, null);
    }

    private static BlockState block(String id) {
        return BLOCKS.computeIfAbsent(id, k -> {
            Identifier key = Identifier.withDefaultNamespace(k);
            if (!BuiltInRegistries.BLOCK.containsKey(key)) {
                LOG.warn("Terrain Diffusion: plants by species: unknown block {}", k);
                return NONE;
            }
            return BuiltInRegistries.BLOCK.getValue(key).defaultBlockState();
        });
    }

    // ---------------------------------------------------------------------------------------------
    // hashing

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static long hash(long seed, int x, int z, int salt) {
        return mix(seed ^ mix(x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + salt * 0x165667B19E3779F9L));
    }

    /** Uniform in [0, 1). */
    static float u(long seed, int x, int z, int salt) {
        return (hash(seed, x, z, salt) >>> 40) / (float) (1L << 24);
    }

    // ---------------------------------------------------------------------------------------------
    // envelopes

    static float trap(float[] t, float v) {
        return FloraCatalogue.trap(t, v);
    }

    private static boolean overlaps(float[] t, float lo, float hi) {
        if (t == null) return true;
        float a = Float.isNaN(t[0]) ? (Float.isNaN(t[1]) ? Float.NEGATIVE_INFINITY : t[1]) : t[0];
        float d = Float.isNaN(t[3]) ? (Float.isNaN(t[2]) ? Float.POSITIVE_INFINITY : t[2]) : t[3];
        return !(hi <= a || lo >= d);
    }

    /** sf^2 or sf^2.5 with exact operations only (identical on every machine). */
    private static double pow(float sf, float exp) {
        double v = (double) sf * sf;
        return exp > 2.25f ? v * Math.sqrt(sf) : v;
    }

    private static float smooth(float a, float b, float x) {
        return FloraFields.smooth(a, b, x);
    }

    private static float clamp(float v, float lo, float hi) {
        return FloraFields.clamp(v, lo, hi);
    }

    /** The same for a column, on an atoll's islet by how far the shore is. */
    private static float siteC(FloraFields f, int k) {
        return f.islet == null || f.islet[k] == 0 ? siteC(f.biome[k]) : f.islet[k] == 1 ? 0f : f.islet[k] / 100f;
    }

    private static float siteS(FloraFields f, int k) {
        return f.islet == null || f.islet[k] == 0 ? siteS(f.biome[k]) : f.islet[k] == 1 ? 0f : f.islet[k] / 100f;
    }

    /** Cover a site multiplier allows, per layer (canopy, shrubs, field), for the biomes that encode structure. */
    private static float siteC(TDBiome b) {
        if (b == null) return 1f;
        return switch (b) {
            case AVALANCHE_TRACK, TIDAL_MUDFLATS, SALT_MARSH, SALT_FLATS, TAKYR_CLAY_PAN, ROCK_GLACIER, POLYGON_GROUND,
                 ALPINE_GLACIER, DEBRIS_COVERED_GLACIER, ICE_SHEET -> 0f;
            case SUBALPINE_MEADOW, PRAIRIE_POTHOLES, WET_MEADOW, GYPSUM_DUNES, COASTAL_DUNE_FIELD -> 0.05f;
            case HEATHLAND, FLOODED_GRASSLAND, FLOODED_SAVANNA, ALPINE_SCREE, SLICKROCK_DOMES, LIMESTONE_PAVEMENT,
                 KARST_STONE_FOREST, HAMADA, TRAVERTINE_TERRACES, GEOTHERMAL_FIELDS, PALSA_MIRE -> 0.1f;
            case OPEN_SAVANNA, MOSSY_LAVA_FIELD, BASALT_PLAINS, BASALT_SCABLAND, LAVA_TUBES -> 0.15f;
            case DEHESA -> 0.3f;
            case BURNED_TAIGA -> 0.3f;
            case SANDY_BEACH -> 0.3f;
            case SHINGLE_BEACH, BLACK_SAND_BEACH -> 0.1f;
            case LICHEN_WOODLAND -> 0.45f;
            case OAK_BARRENS -> 0.35f;
            case KIPUKA_FOREST -> 1.2f;
            default -> 1f;
        };
    }

    private static float siteS(TDBiome b) {
        if (b == null) return 1f;
        return switch (b) {
            case ROCK_GLACIER, ALPINE_GLACIER, DEBRIS_COVERED_GLACIER, ICE_SHEET, TIDAL_MUDFLATS -> 0f;
            case SALT_FLATS, TAKYR_CLAY_PAN -> 0.05f;
            case SHINGLE_BEACH, BLACK_SAND_BEACH -> 0.1f;
            case SANDY_BEACH -> 0.25f;
            case PRAIRIE_POTHOLES, WET_MEADOW, GYPSUM_DUNES, COASTAL_DUNE_FIELD, SALT_MARSH, ALPINE_SCREE, POLYGON_GROUND,
                 TRAVERTINE_TERRACES, GEOTHERMAL_FIELDS -> 0.3f;
            case MOSSY_LAVA_FIELD, BASALT_PLAINS, BASALT_SCABLAND, LAVA_TUBES, SLICKROCK_DOMES, LIMESTONE_PAVEMENT,
                 KARST_STONE_FOREST, HAMADA, SUBALPINE_MEADOW, FLOODED_GRASSLAND, FLOODED_SAVANNA -> 0.45f;
            case AVALANCHE_TRACK, PALSA_MIRE -> 0.6f;
            case HEATHLAND, BURNED_TAIGA -> 1.25f;
            default -> 1f;
        };
    }

    private static float siteF(TDBiome b) {
        if (b == null) return 1f;
        return switch (b) {
            case ALPINE_GLACIER, DEBRIS_COVERED_GLACIER, ICE_SHEET -> 0f;
            case SALT_FLATS, TAKYR_CLAY_PAN -> 0.05f;
            case ROCK_GLACIER -> 0.1f;
            case TIDAL_MUDFLATS -> 0.2f;
            case TRAVERTINE_TERRACES, GEOTHERMAL_FIELDS, SLICKROCK_DOMES, LIMESTONE_PAVEMENT, KARST_STONE_FOREST, HAMADA -> 0.4f;
            case GYPSUM_DUNES, COASTAL_DUNE_FIELD, ALPINE_SCREE -> 0.5f;
            case MOSSY_LAVA_FIELD, BASALT_PLAINS, BASALT_SCABLAND, LAVA_TUBES, POLYGON_GROUND -> 0.6f;
            case SUBALPINE_MEADOW, BURNED_TAIGA -> 1.2f;
            default -> 1f;
        };
    }

    /** How well a place lies in the range of a ground plant: 1 in its middle, 0 outside. */
    static float range(FloraFields f, Species s, int k) {
        return GroundCover.range(s, f.t[k], f.tStd[k], f.p[k], f.pCv[k], f.dry[k], f.w[k], f.sal[k], f.slope[k], f.elev[k], f.coast[k]);
    }

    // ---------------------------------------------------------------------------------------------

    /**
     * One woody plant decided for a grid cell. {@code dead}: a tree of the stand before a burn or windthrow, placed
     * as a live tree for the disturbance veto to remove (it leaves a charred or weathered snag or a fallen log of
     * the same species and size); {@code exempt}: a tree of the young cohort after such an event, which the veto
     * must not remove; {@code age}: the stand age it was decided with; {@code cls}: its size class (0 cold or
     * stunted, 1 young, 2 mature, 3 old growth).
     */
    private record Tree(int x, int z, Species sp, Form form, int layer, float radius, float opacity, boolean snag,
                        boolean dead, boolean exempt, float age, int cls, TreeForm living, float height, float full, float years) {
        Tree(int x, int z, Species sp, Form form, int layer, float radius, float opacity, boolean snag,
             boolean dead, boolean exempt, float age, int cls) {
            this(x, z, sp, form, layer, radius, opacity, snag, dead, exempt, age, cls, null, 0f, 0f, 0f);
        }

        /** One in the shade of a bigger tree: lower, with the years of growth of its height, so that it does not shoot up as soon as it lives. */
        Tree suppressed(float share) {
            float low = height * share;
            return new Tree(x, z, sp, form, layer, radius * share, opacity, snag, dead, exempt, age, cls, living, low, full,
                    living == null ? years * share : TreeLife.yearsAt(living, low, full));
        }
    }

    /**
     * The woody plants decided for one chunk in a world with living trees, before thinning: worked out once and shared
     * by the nine chunks whose trees meet them.
     */
    private record Stand(long stamp, long seed, int cx, int cz, List<Tree> trees) {
    }

    private static final int STAND_SLOTS = 1024;
    private static final java.util.concurrent.atomic.AtomicReferenceArray<Stand> STANDS =
            new java.util.concurrent.atomic.AtomicReferenceArray<>(STAND_SLOTS);

    private static Stand stand(LocalTerrainProvider provider, long seed, Resolved res, FloraCatalogue cat, FloraFields own, int cx, int cz) {
        long stamp = LocalTerrainProvider.cacheStamp();
        int slot = (int) (hash(0x57A2DL, cx >> 4, cz >> 4, 5) & (STAND_SLOTS - 1));
        Stand s = STANDS.get(slot);
        if (s != null && s.cx == cx && s.cz == cz && s.stamp == stamp && s.seed == seed) return s;
        FloraFields f = own != null ? own : new FloraFields(provider, cx, cz);
        List<Tree> trees = List.of();
        if (f.ok) {
            Run r = new Run(null, null, seed, res, cat, f, cx, cz);
            r.decideWoody();
            trees = List.copyOf(r.trees);
        }
        s = new Stand(stamp, seed, cx, cz, trees);
        STANDS.set(slot, s);
        return s;
    }

    /** The living form of a catalogue form, or null while it has none. */
    public static TreeForm living(Form form) {
        return TreeForm.get(form.living());
    }

    /** Living form and species of the names the disturbance field plants. */
    private static final Map<String, Species> BY_FORM = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Grows one living tree or shrub by the name of its form in the block-tree catalogue (for the shrubs of avalanche
     * paths, scars and burns); false if no species has such a form.
     */
    public static boolean placeLiving(WorldGenLevel level, String name, BlockPos pos, long h) {
        FloraCatalogue cat = FloraCatalogue.get();
        String living = null;
        Species sp = BY_FORM.get(name);
        if (sp == null) {
            search:
            for (Species s : cat.all) {
                for (Form[] forms : new Form[][]{s.mature, s.small, s.old, s.cold}) {
                    for (Form f : forms) {
                        if (f.id().equals(name)) {
                            sp = s;
                            BY_FORM.put(name, s);
                            break search;
                        }
                    }
                }
            }
            if (sp == null) return false;
        }
        for (Form[] forms : new Form[][]{sp.mature, sp.small, sp.old, sp.cold}) {
            for (Form f : forms) if (living == null && f.id().equals(name)) living = f.living();
        }
        TreeForm lf = TreeForm.get(living);
        if (lf == null) return false;
        LivingTreePlacer.Plan plan = new LivingTreePlacer.Plan();
        float a = ((h >>> 20) & 0xFFFF) / 65536f, b = ((h >>> 40) & 0xFFFF) / 65536f;
        float full = lf.hLo + (lf.hHi - lf.hLo) * a, years = lf.years * (0.35f + 0.5f * b);
        plan.form = lf;
        plan.seed = h;
        plan.foot = pos;
        plan.height = TreeLife.heightAt(lf, years, full);
        plan.ground = (x, z) -> level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z);
        if (level instanceof net.minecraft.server.level.WorldGenRegion r) plan.round(r.getCenter().getMinBlockX(), r.getCenter().getMinBlockZ());
        Neighbours none = new Neighbours();
        none.begin(plan.height, Math.max(1f, plan.height * lf.radiusOpen));
        if (!LivingTreePlacer.place(level, plan, none)) return false;
        LivingTrees.add(level, pos, sp.id, lf, h, years, full, plan.height, 0);
        return true;
    }

    /** One chunk's work. */
    private static final class Run {
        final WorldGenLevel level;
        final ChunkGenerator gen;
        final FloraCatalogue cat;
        final FloraFields f;
        final FloraZones zones;
        final GroundCover cover;
        final int cx, cz;
        final long seed;
        final Resolved res;
        final float noiseOx, noiseOz;
        /** Species that can grow somewhere in the window, per layer. */
        final List<Species> spE = new ArrayList<>(), spC = new ArrayList<>(), spUS = new ArrayList<>(),
                spF = new ArrayList<>(), spG = new ArrayList<>();
        /** Cover potential of the canopy and emergent layers per window column; NaN until asked for. */
        final float[] cC, cE;
        final List<Tree> trees = new ArrayList<>();
        final float[] light = new float[256];
        final BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        /** Living trees, and how far outside the chunk trees are decided (0: only its own, see {@link Stand}). */
        final boolean lives = WorldFlora.livingTrees();
        final int dm = lives ? 0 : DM;

        /** Gaps of the shifting mosaic that may cover a column of the window, youngest first. */
        final List<StandMosaic.Gap> gaps;
        /** Per window column, computed when first asked for: stand age (-1 = not yet), kind, establishment light, pre-event stand age and light. */
        final short[] sAge;
        final byte[] sKind;
        final float[] sLight, sPreLight;
        final short[] sPre, sEvent;
        /** Disturbance field samples of the 3 x 3 chunks round this one (null: not fetched or none). */
        private final DisturbanceField.Sample[] dist = new DisturbanceField.Sample[9];
        private final boolean[] distDone = new boolean[9];
        private final boolean distOn;

        Run(WorldGenLevel level, ChunkGenerator gen, FloraCatalogue cat, FloraFields f, int cx, int cz) {
            this(level, gen, level.getSeed(), resolve(level, cat), cat, f, cx, cz);
        }

        /** {@code level}, {@code gen} and {@code res} may be null to decide the woody plants only (measurements). */
        Run(WorldGenLevel level, ChunkGenerator gen, long seed, Resolved res, FloraCatalogue cat, FloraFields f, int cx, int cz) {
            this.level = level;
            this.gen = gen;
            this.cat = cat;
            this.f = f;
            this.zones = FloraZones.get();
            this.cover = GroundCover.get();
            this.cx = cx;
            this.cz = cz;
            this.seed = seed;
            this.res = res;
            this.gaps = StandMosaic.near(seed, cx - DM_LIVING, cz - DM_LIVING, cx + 15 + DM_LIVING, cz + 15 + DM_LIVING);
            int nn = FloraFields.N * FloraFields.N;
            sAge = new short[nn];
            java.util.Arrays.fill(sAge, (short) -1);
            sKind = new byte[nn];
            sLight = new float[nn];
            sPreLight = new float[nn];
            sPre = new short[nn];
            sEvent = new short[nn];
            distOn = WorldDisturbance.enabled();
            long m = mix(seed);
            this.noiseOx = (float) ((m & 0xFFFF) * 3.7);
            this.noiseOz = (float) (((m >>> 16) & 0xFFFF) * 3.7);
            int n = FloraFields.N * FloraFields.N;
            cC = new float[n];
            cE = new float[n];
            java.util.Arrays.fill(cC, Float.NaN);
            java.util.Arrays.fill(cE, Float.NaN);
            prefilter();
        }

        float nz(FastNoiseLite n, int x, int z, float shift) {
            return n.at(ExactPlaces.of(x, noiseOx) + shift, ExactPlaces.of(z, noiseOz) - shift);
        }

        /** Drops the species whose envelope misses the whole window (exact: they would score zero everywhere). */
        private void prefilter() {
            int n = FloraFields.N * FloraFields.N;
            float[] lo = new float[Axis.values().length], hi = new float[Axis.values().length];
            java.util.Arrays.fill(lo, Float.POSITIVE_INFINITY);
            java.util.Arrays.fill(hi, Float.NEGATIVE_INFINITY);
            for (Axis a : Axis.values()) {
                float[] arr = array(a);
                float l = Float.POSITIVE_INFINITY, h = Float.NEGATIVE_INFINITY;
                if (a == Axis.DRY) {
                    float[] w = f.w;
                    for (int k = 0; k < n; k++) {
                        float v = arr[k];
                        l = Math.min(l, v);
                        h = Math.max(h, v + 1.5f * w[k]);
                    }
                } else {
                    for (int k = 0; k < n; k++) {
                        float v = arr[k];
                        l = Math.min(l, v);
                        h = Math.max(h, v);
                    }
                }
                lo[a.ordinal()] = l;
                hi[a.ordinal()] = h;
            }
            boolean[] present = new boolean[zones.count];
            for (int k = 0; k < n; k++) {
                present[f.zoneA[k]] = true;
                present[f.zoneB[k]] = true;
            }
            boolean[] seen = new boolean[TDBiome.values().length];
            for (TDBiome b : f.biome) if (b != null) seen[b.ordinal()] = true;
            List<float[]> covers = new ArrayList<>();
            for (TDBiome b : TDBiome.values()) {
                if (seen[b.ordinal()] && cover.of(b) != null) covers.add(cover.of(b));
            }
            for (Species s : cat.all) {
                if (lives ? s.classic : s.living) continue;
                if (s.layer == Layer.F || s.layer == Layer.G) {
                    boolean here = false;
                    for (float[] c : covers) here |= c[s.index] > 0f;
                    for (Axis a : Axis.values()) {
                        if (!here) break;
                        here = overlaps(s.env(a), lo[a.ordinal()], hi[a.ordinal()]);
                    }
                    if (here) (s.layer == Layer.F ? spF : spG).add(s);
                    continue;
                }
                // the zones of the window must list the species; a core species stays even where the climate
                // misses its envelope (its site axes must still fit)
                boolean listed = false, core = false;
                for (int zi = 0; zi < zones.count; zi++) {
                    if (!present[zi]) continue;
                    listed |= zones.allow[zi][s.index] > 0f;
                    core |= zones.core[zi][s.index] > 0f;
                }
                if (!listed) continue;
                boolean ok = true;
                for (Axis a : Axis.values()) {
                    if (core && a != Axis.W && a != Axis.SAL && a != Axis.SLOPE) continue;
                    if (!overlaps(s.env(a), lo[a.ordinal()], hi[a.ordinal()])) {
                        ok = false;
                        break;
                    }
                }
                if (!ok) continue;
                switch (s.layer) {
                    case E -> spE.add(s);
                    case C -> spC.add(s);
                    case U, S -> spUS.add(s);
                    default -> {
                    }
                }
            }
        }

        float[] array(Axis a) {
            return switch (a) {
                case DRY -> f.dry;
                case TMAX -> f.tMax;
                case TMIN -> f.tMin;
                case W -> f.w;
                case SAL -> f.sal;
                case SLOPE -> f.slope;
                case T -> f.t;
                case P -> f.p;
                case PCV -> f.pCv;
                case TSTD -> f.tStd;
                case ELEV -> f.elev;
                case COAST -> f.coast;
            };
        }

        /** Weight of the species in the column's zone (two zones mix at a biome border); 0 = not of this biome. */
        float zAllow(Species s, int k) {
            float v = zones.allow[f.zoneA[k]][s.index];
            float m = f.zoneMix[k];
            return m > 0f ? v + m * (zones.allow[f.zoneB[k]][s.index] - v) : v;
        }

        /** How much the species is a core species of the column's zone (0..1). */
        float zCore(Species s, int k) {
            float v = zones.core[f.zoneA[k]][s.index];
            float m = f.zoneMix[k];
            return m > 0f ? v + m * (zones.core[f.zoneB[k]][s.index] - v) : v;
        }

        private float zBlend(float[] a, int k) {
            float v = a[f.zoneA[k]];
            float m = f.zoneMix[k];
            return m > 0f ? v + m * (a[f.zoneB[k]] - v) : v;
        }

        /**
         * Suitability of a column for a species: its weight in the biome's zone x the site (waterlogging, salt,
         * slope, and water at hand for riparian species) x the climate envelope. A core species of the zone keeps
         * {@link FloraZones#CORE_FLOOR} where the climate misses its envelope: the biome was classified from a
         * displaced and corrected climate, and its own plants must still grow in it.
         */
        float suit(Species s, int k) {
            float zw = zAllow(s, k);
            if (zw <= 0f) return 0f;
            float site = trap(s.env(Axis.W), f.w[k]);
            if (site <= 0f) return 0f;
            site *= trap(s.env(Axis.SAL), f.sal[k]) * trap(s.env(Axis.SLOPE), f.slope[k]);
            if (s.riparian) {
                // riparian species: on wet ground (banks, flood plains, seeps) anywhere; on dry upland only where
                // the climate itself is well wetter than the species needs (figs in rainforest, not in savanna)
                float[] e = s.env(Axis.DRY);
                float b = e != null && !Float.isNaN(e[1]) ? e[1] : 1f;
                site *= Math.max(smooth(0.3f, 0.65f, f.w[k]), smooth(b + 0.6f, b + 1.4f, f.dry[k]));
            }
            if (site <= 0f) return 0f;
            float floor = FloraZones.CORE_FLOOR * zCore(s, k);
            float c = trap(s.env(Axis.DRY), f.dry[k] + 1.5f * s.phi * f.w[k]);
            if (c > 0f) c *= trap(s.env(Axis.TMAX), f.tMax[k]) * trap(s.env(Axis.TMIN), f.tMin[k]);
            if (c > 0f) c *= trap(s.env(Axis.T), f.t[k]) * trap(s.env(Axis.P), f.p[k]);
            if (c > 0f) c *= trap(s.env(Axis.PCV), f.pCv[k]) * trap(s.env(Axis.TSTD), f.tStd[k]);
            if (c > 0f) c *= trap(s.env(Axis.ELEV), f.elev[k]) * trap(s.env(Axis.COAST), f.coast[k]);
            return zw * site * Math.max(c, floor);
        }

        /** Steep response of cover to suitability. */
        static float gCover(float s) {
            return smooth(0.08f, 0.45f, s);
        }


        float coverC(int k) {
            float v = cC[k];
            if (Float.isNaN(v)) {
                v = 0f;
                for (Species s : spC) v = Math.max(v, s.cover * gCover(suit(s, k)));
                v *= siteC(f, k) * zBlend(zones.tree, k);
                cC[k] = v;
            }
            return v;
        }

        float coverE(int k) {
            float v = cE[k];
            if (Float.isNaN(v)) {
                v = 0f;
                for (Species s : spE) v = Math.max(v, s.cover * gCover(suit(s, k)));
                v *= siteC(f, k) * zBlend(zones.tree, k) * Math.min(1f, zBlend(zones.giant, k));
                cE[k] = v;
            }
            return v;
        }

        /** How closed the forest of a column is: 0 for single trees in grassland, 1 under a full canopy. */
        private float closed(int x, int z) {
            return smooth(0.25f, 0.8f, coverCEff(x, z));
        }

        /** Canopy cover at a column, averaged with its neighbours three blocks away (edges thin out). */
        float coverCEff(int x, int z) {
            float c = coverC(f.k(x, z));
            float n = 0f;
            int m = 0;
            int[][] d = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}};
            for (int[] o : d) {
                if (f.inside(x + o[0], z + o[1])) {
                    n += coverC(f.k(x + o[0], z + o[1]));
                    m++;
                }
            }
            return m == 0 ? c : Math.min(c, 0.5f * c + 0.5f * n / m);
        }

        // ------------------------------------------------------------------ stand age

        /**
         * The stand at a window column (its index, after filling the memo): the youngest of the canopy gap of the
         * shifting mosaic ({@link StandMosaic}) and the stand-replacing burn or windthrow of the disturbance field
         * ({@link DisturbanceField}; burns only exist where forest fires are switched on). Gives the stand age
         * (years since that event), its kind, and the light its canopy trees grew up in: about full light in a
         * burn or a big gap, little in a small gap, falling towards the light under a closed canopy as the trees
         * of the first generation die and those that grew up in their shade take their place.
         */
        int stand(int x, int z) {
            int k = f.k(x, z);
            if (sAge[k] >= 0) return k;
            float st = stretch(x, z, k);
            StandMosaic.Stand m = StandMosaic.at(gaps, x, z, st, st > 1f ? WindField.dirAt(seed, x, z) : 0.0);
            int age = m.age();
            float lEst = m.establishmentLight();
            byte kind = K_GAP;
            int ev = -1;
            DisturbanceField.Sample s = distOn ? sample(x, z) : null;
            if (s != null && s.any) {
                int c = s.idx(x, z);
                byte t = s.type[c];
                boolean burn = t == DisturbanceField.BURN && s.sev[c] != DisturbanceField.SEV_SURFACE;
                if ((burn || t == DisturbanceField.WINDTHROW) && s.age[c] <= age) {
                    ev = s.age[c];
                    kind = burn ? K_BURN : K_WIND;
                }
            }
            float lMos = L_UNDER + (lEst - L_UNDER) * (float) Math.exp(-age / GENERATION);
            if (kind == K_GAP) {
                sAge[k] = (short) age;
                sLight[k] = Math.max(L_UNDER, lMos);
            } else {
                // the stand before the event had grown since the gap that made it
                sPre[k] = (short) Math.max(0, age - ev);
                sPreLight[k] = Math.max(L_UNDER, L_UNDER + (lEst - L_UNDER) * (float) Math.exp(-(age - ev) / GENERATION));
                sEvent[k] = (short) ev;
                sAge[k] = (short) ev;
                float lOpen = kind == K_BURN ? 1f : 0.85f;
                sLight[k] = L_UNDER + (lOpen - L_UNDER) * (float) Math.exp(-ev / GENERATION);
            }
            sKind[k] = kind;
            return k;
        }

        /** The disturbance field over the chunk holding (x, z) (one of the 3 x 3 round this one). */
        private DisturbanceField.Sample sample(int x, int z) {
            int i = ((x >> 4) - (cx >> 4) + 1) + 3 * ((z >> 4) - (cz >> 4) + 1);
            if (i < 0 || i >= 9) return null;
            if (!distDone[i]) {
                distDone[i] = true;
                dist[i] = DisturbanceHooks.sample(seed, x, z);
            }
            return dist[i];
        }

        /**
         * How far gaps are drawn out across the storm wind at a column (1 = round): upper slopes facing into the
         * wind (topographic position over 20 m above the surroundings, ground rising into the wind) only.
         */
        private float stretch(int x, int z, int k) {
            float e = clamp(f.tpiS[k] / 20f, 0f, 1f) * smooth(0.1f, 0.4f, f.slope[k]);
            if (e <= 0f || !f.inside(x - 3, z - 3) || !f.inside(x + 3, z + 3)) return 1f;
            float gx = (f.ground[f.k(x + 3, z)] - f.ground[f.k(x - 3, z)]) / 6f;
            float gz = (f.ground[f.k(x, z + 3)] - f.ground[f.k(x, z - 3)]) / 6f;
            float g = (float) Math.sqrt(gx * gx + gz * gz);
            if (g < 1e-3f) return 1f;
            double w = WindField.dirAt(seed, x, z);
            // a face looks into the wind where the ground rises in the direction the wind blows
            float windward = Math.max(0f, (float) ((gx * Math.cos(w) + gz * Math.sin(w)) / g));
            return 1f + (float) (StandMosaic.STRETCH_MAX - 1) * e * windward;
        }

        /**
         * Canopy trees per candidate by stand age: none in the open gap (the first years: herbs, shrubs and
         * seedlings), a closing thicket of young trees by about 12 years, a little denser than the mature stand
         * while young (self-thinning then takes stems out through the crown competition of {@link #thinned}).
         */
        static float density(float age) {
            return smooth(3f, 12f, age) * (1f + 0.15f * (1f - smooth(20f, 60f, age)));
        }

        // stand context of the lottery (succession light; negative: none)
        private float succL = -1f, succAge = StandMosaic.HORIZON;
        private boolean succFire;

        private void succession(float light, float age, boolean fire) {
            succL = light;
            succAge = age;
            succFire = fire;
        }

        private void noSuccession() {
            succL = -1f;
            succAge = StandMosaic.HORIZON;
            succFire = false;
        }

        float stand(Species s, int x, int z) {
            return 0.35f + 0.65f * (1f + nz(STAND, x, z, 101.3f * (s.index + 1))) ;
        }

        private int rpX = Integer.MIN_VALUE, rpZ;
        private BiomeClassifier.Realm rpRealm;
        private BiomeClassifier.Province rpProv;

        /**
         * Regional weighting: floristic realm and geological province, read once per 64-block cell (both change
         * over hundreds of kilometres), so every window sees the same value for a cell.
         */
        double realmProv(Species s, int x, int z) {
            if (s.realm.isEmpty() && s.province.isEmpty()) return 1.0;
            int qx = x >> 6, qz = z >> 6;
            if (rpX != qx || rpZ != qz) {
                rpX = qx;
                rpZ = qz;
                rpRealm = null;
                rpProv = null;
            }
            double mx = ((qx << 6) + 32) * (double) f.mpb, mz = ((qz << 6) + 32) * (double) f.mpb;
            double v = 1.0;
            if (!s.realm.isEmpty()) {
                if (rpRealm == null) rpRealm = BiomeClassifier.realm(mx, mz);
                v *= s.realmFactor(rpRealm);
            }
            if (!s.province.isEmpty()) {
                if (rpProv == null) rpProv = RockCountry.around(mx, mz);
                v *= s.provinceFactor(rpProv);
            }
            return v;
        }

        /** How close a species is to its cold limit: 0 at the limit, 1 well inside. */
        float coldVigour(Species s, int k) {
            float v = 1f;
            float[] tm = s.env(Axis.TMAX);
            if (tm != null && !Float.isNaN(tm[0]) && !Float.isNaN(tm[1]) && tm[1] > tm[0]) {
                v = Math.min(v, clamp((f.tMax[k] - tm[0]) / (tm[1] - tm[0]), 0f, 1f));
            }
            float[] t = s.env(Axis.T);
            if (t != null && !Float.isNaN(t[0]) && !Float.isNaN(t[1]) && t[1] > t[0]) {
                v = Math.min(v, clamp((f.t[k] - t[0]) / (t[1] - t[0]), 0f, 1f));
            }
            // a core species of the biome is not at its limit there, whatever the column's own climate says
            v = Math.max(v, 0.75f * zCore(s, k));
            // exposure (ridges near the sea or high up) stunts trees too
            return v * (1f - 0.5f * f.expo[k]);
        }

        /**
         * Lottery among {@code list}: weight = w * realm * stand * suitability^k, times the succession weight of
         * the stand when one is set ({@link #succession}).
         */
        private double[] pickW = new double[16];

        Species pick(List<Species> list, int x, int z, int k, float u, float exp) {
            double total = 0;
            if (pickW.length < list.size()) pickW = new double[list.size()];
            double[] w = pickW;
            java.util.Arrays.fill(w, 0, list.size(), 0.0);
            for (int i = 0; i < list.size(); i++) {
                Species s = list.get(i);
                float sf = suit(s, k);
                if (sf <= 0f) continue;
                // the floristic realm does not weigh on a core species: the biome itself says where it grows
                double rp = realmProv(s, x, z);
                double co = zCore(s, k);
                double wi = s.weight * (rp + co * (1.0 - rp)) * stand(s, x, z) * pow(sf, exp);
                if (s.oldOnly) wi *= succAge < DEV_OLD ? 0 : 0.35;
                if (succL >= 0f) wi *= s.successionWeight(succL, succFire);
                w[i] = wi;
                total += wi;
            }
            if (total <= 0) return null;
            double t = u * total;
            int n = list.size();
            for (int i = 0; i < n; i++) {
                t -= w[i];
                if (t < 0 && w[i] > 0) return list.get(i);
            }
            for (int i = n - 1; i >= 0; i--) if (w[i] > 0) return list.get(i);
            return null;
        }

        boolean run() {
            long t0 = DBG ? System.nanoTime() : 0L;
            // what people laid out is known before the first plant asks for its place
            town = SettlementVeto.ready(cx, cz);
            if (lives) gather();
            else decideWoody();
            if (town && !lives) trees.removeIf(t -> SettlementVeto.vetoed(t.x, t.z, true));
            // (few chunks have a way into a cave in reach of their trees)
            caves = !(level instanceof net.minecraft.server.level.ServerLevel) && CaveWays.any(cx - 16, cz - 16, cx + 31, cz + 31);
            if (caves) trees.removeIf(this::beforeCave);
            lightMap();
            long t1 = DBG ? System.nanoTime() : 0L;
            boolean any = false;
            int dbgIn = 0, dbgOk = 0;
            for (Tree t : trees) {
                if (t.x >= cx && t.x < cx + 16 && t.z >= cz && t.z < cz + 16) {
                    if (!lives && thinned(t)) continue;
                    dbgIn++;
                    long tp = DBG ? System.nanoTime() : 0L;
                    boolean ok = placeWoody(t);
                    if (DBG) {
                        long dt = System.nanoTime() - tp;
                        FORMT.computeIfAbsent((t.snag ? "snag" : t.form.id()) + (ok ? "" : "!"), q -> new java.util.concurrent.atomic.AtomicLongArray(2)).addAndGet(0, dt);
                        FORMT.get((t.snag ? "snag" : t.form.id()) + (ok ? "" : "!")).incrementAndGet(1);
                        PL.addAndGet(t.layer, System.nanoTime() - tp);
                        PL.incrementAndGet(t.layer + 4);
                        if (ok) PL.incrementAndGet(9);
                    }
                    if (ok) dbgOk++;
                    any |= ok;
                }
            }
            long t2 = DBG ? System.nanoTime() : 0L;
            any |= deadwood();
            if (!lives) overWays();
            if (!lives && caves) CaveWays.clear(level, cx - 8, cz - 8, cx + 23, cz + 23);
            long t3 = DBG ? System.nanoTime() : 0L;
            boolean g = ground();
            any |= g;
            if (DBG) {
                long t4 = System.nanoTime();
                PROF[1].addAndGet(t1 - t0);
                PROF[2].addAndGet(t2 - t1);
                PROF[3].addAndGet(t3 - t2);
                PROF[4].addAndGet(t4 - t3);
            }
            if (DBG) {
                int kc = f.k(cx + 8, cz + 8);
                CLIM[0].add(coverC(kc)); CLIM[1].add(f.dry[kc]); CLIM[2].add(f.pCv[kc]); CLIM[3].add(f.w[kc]);
                CLIM[4].add(f.tStd[kc]); CLIM[5].add(f.t[kc]); CLIM[6].add(f.p[kc]);
            }
            if (DBG) why.forEach((k, v) -> WHY.computeIfAbsent(k, q -> new java.util.concurrent.atomic.AtomicLong()).addAndGet(v));
            if (DBG && Boolean.getBoolean("td.flora.debug.chunks")) LOG.info("FLORADBG chunk {} {} sp E{} C{} US{} F{} G{} trees {} in {} placed {} ground {} why {} forms {} conf {}",
                    cx, cz, spE.size(), spC.size(), spUS.size(), spF.size(), spG.size(), trees.size(), dbgIn, dbgOk, g, why, res.forms.size(), res.configured.size());
            return any;
        }

        /** Whether a tree would stand beside a way into a cave, or a bush on it. Those round it have already made room for it: a gap stays. */
        private boolean beforeCave(Tree t) {
            if (!CaveWays.bars(t.x, t.z, t.layer == L_S && t.radius < 2f && t.height <= 4f)) return false;
            var l = CaveWays.left;
            if (l != null && t.x >= cx && t.x < cx + 16 && t.z >= cz && t.z < cz + 16) l.accept(BlockPos.asLong(t.x, 0, t.z));
            return true;
        }

        /** Trees made of blocks are written whole: their leaves low over a street or road go again, whichever was made first. */
        private void overWays() {
            final int r = 8;
            if (!SettlementVeto.ways(cx - r, cz - r, cx + 15 + r, cz + 15 + r)) return;
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int z = cz - r; z <= cz + 15 + r; z++)
                for (int x = cx - r; x <= cx + 15 + r; x++) {
                    int floor = SettlementVeto.crownFloor(x, z);
                    if (floor == Integer.MIN_VALUE) continue;
                    for (int y = floor - 1; y >= floor - 4; y--) {
                        BlockState s = level.getBlockState(p.set(x, y, z));
                        if (s.is(Blocks.VINE) || s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT)) level.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
        }

        // ------------------------------------------------------------------ living trees

        /**
         * The trees of this chunk and of the {@link Neighbours#REACH} blocks round it, thinned: each one's fate is
         * settled by the trees within reach of it, all of which are known, so every chunk comes to the same stand.
         * A tree that loses to a bigger neighbour stays as a suppressed one under its crown if it bears the shade.
         */
        private void gather() {
            LocalTerrainProvider provider = LocalTerrainProvider.getInstance();
            List<Tree> all = new ArrayList<>(192);
            for (int dz = -16; dz <= 16; dz += 16) {
                for (int dx = -16; dx <= 16; dx += 16) {
                    all.addAll(FloraFeature.stand(provider, seed, res, cat, dx == 0 && dz == 0 ? f : null, cx + dx, cz + dz).trees);
                }
            }
            // where people live no wild tree stands, and none that is gone shades or thins the others
            if (town) all.removeIf(t -> t.x < cx - 16 || t.x > cx + 31 || t.z < cz - 16 || t.z > cz + 31 || SettlementVeto.vetoed(t.x, t.z, true) || SettlementVeto.meets(t.x, t.z, t.radius));
            int x0 = cx - DM_LIVING, z0 = cz - DM_LIVING, x1 = cx + 15 + DM_LIVING, z1 = cz + 15 + DM_LIVING;
            for (Tree t : all) {
                if (t.x < x0 || t.x > x1 || t.z < z0 || t.z > z1) continue;
                float share = survives(t, all);
                if (share <= 0f) continue;
                trees.add(share < 1f ? t.suppressed(share) : t);
                plan.beards |= t.living != null && t.living.flag("moss") > 0f;
            }
        }

        /**
         * How far trunks stand apart, as a share of the two crown radii together: crowns of closed forest reach into each other;
         * trees at the cold limit stand apart, for it is the ground and not the light that they are short of.
         */
        private float spread(Tree t) {
            float apart = t.living == null ? 0f : t.living.flag("apart");
            return apart > 0f ? apart : THIN;
        }

        /** 1 for a tree that holds its place, a smaller share of its size for a suppressed one, 0 for none. */
        private float survives(Tree t, List<Tree> all) {
            boolean canopy = t.layer == L_C || t.layer == L_E;
            float rankT = rank(t);
            float share = 1f;
            for (Tree o : all) {
                if (o == t || o.living == null && t.living == null && !canopy) continue;
                int dx = Math.abs(o.x - t.x), dz = Math.abs(o.z - t.z);
                if (dx > DM_LIVING || dz > DM_LIVING) continue;
                boolean oc = o.layer == L_C || o.layer == L_E;
                if (!oc && canopy) continue;
                float d2 = dx * dx + dz * dz;
                if (oc && !canopy) {
                    // shrubs and understory keep clear of the trunks only
                    if (d2 < 4.5f) return 0f;
                    continue;
                }
                float ro = rank(o);
                if (ro < rankT || ro == rankT && (o.x > t.x || o.x == t.x && o.z > t.z)) continue;
                float reach = Math.min(DM_LIVING, (canopy ? 0.5f * (spread(o) + spread(t)) : 0.55f) * (o.radius + t.radius));
                if (d2 >= reach * reach) continue;
                if (!canopy || t.dead || o.dead) {
                    if (d2 < 2.5f || !t.dead) return 0f;
                    continue;
                }
                // a dead tree is one of the big ones that died where it stood; the small suppressed ones rot unseen
                if (t.snag) return 0f;
                // self-thinning: the shade-tolerant wait under the canopy, the others are gone
                if (d2 < 5f || u(seed, t.x, t.z, t.layer * 16 + 11) > 0.12f + 0.5f * t.sp.tau * t.sp.tau) return 0f;
                share = Math.min(share, 0.32f + 0.25f * u(seed, t.x, t.z, t.layer * 16 + 3));
            }
            return share;
        }

        private final Neighbours others = new Neighbours();
        private final LivingTreePlacer.Plan plan = new LivingTreePlacer.Plan();

        private boolean placeLiving(Tree t, int x, int y, int z) {
            if (!t.exempt && !t.dead && DisturbanceHooks.wouldVeto(seed, x, z)) return false;
            TreeForm lf = t.living;
            others.begin(t.height, Math.max(1f, lf.crown(t.height, lf.radiusOpen)));
            for (Tree o : trees) {
                if (o == t || o.living == null || o.dead || o.snag || o.height < 0.35f * t.height) continue;
                int ox = o.x - x, oz = o.z - z;
                if (Math.abs(ox) > DM_LIVING || Math.abs(oz) > DM_LIVING || !f.inside(o.x, o.z)) continue;
                others.add(ox, oz, f.ground[f.k(o.x, o.z)] - f.ground[f.k(x, z)], o.height, Math.max(1f, o.living.crown(o.height, o.living.radiusOpen)),
                        o.height * o.living.baseForest);
            }
            plan.form = lf;
            plan.seed = hash(seed, x, z, t.layer * 16 + 9);
            plan.foot = new BlockPos(x, y, z);
            plan.height = t.height;
            plan.reset();
            plan.ground = this::groundY;
            plan.round(cx, cz);
            if (hung(lf)) plan.hangs = (hx, hz) -> hangs(t, hx, hz);
            int k = f.k(x, z);
            plan.bared = Math.max(f.rockP[k], smooth(2f, 5f, relief(x, z, 2)) * 0.7f);
            plan.stand = closed(x, z);
            float wind = lf.flag("wind");
            if (wind > 0f) {
                // flagged trees grow away from the wind that blows there
                double w = com.github.xandergos.terraindiffusionmc.worldgen.disturbance.WindField.dirAt(seed, x, z);
                plan.leanX = 0.3f * wind * (float) Math.cos(w);
                plan.leanZ = 0.3f * wind * (float) Math.sin(w);
            }
            if (t.snag || t.dead) return dead(t, x, y, z, k);
            if (!LivingTreePlacer.place(level, plan, others)) return false;
            var rec = LivingTrees.add(level, plan.foot, t.sp.id, lf, plan.seed, t.years, t.full, t.height, 0);
            rec.leanX = plan.leanX;
            rec.leanZ = plan.leanZ;
            if (COUNT) {
                tab("L|" + f.biome[k].path + "|" + (t.layer == L_C || t.layer == L_E ? "tree" : "shrub") + "|" + t.sp.id);
                for (int i = 0; i < plan.hung; i++) tab("H|" + f.biome[k].path + "|hung|" + t.sp.id);
            }
            return true;
        }

        private static boolean hung(TreeForm form) {
            return form.flag("vine") + form.flag("moss") > 0f;
        }

        /** Whether lianas and beards of a tree may hang in a column, and not those of another whose crown is there too. */
        private boolean hangs(Tree t, int x, int z) {
            if (hangers == null) {
                hangers = trees.stream().filter(o -> o.living != null && !o.dead && !o.snag && hung(o.living)).toArray(Tree[]::new);
                hangerReach = new float[hangers.length];
                for (int i = 0; i < hangers.length; i++) hangerReach[i] = Hangings.reach(hangers[i].living, hangers[i].height);
            }
            float own = ((x - t.x) * (x - t.x) + (z - t.z) * (z - t.z)) / Hangings.reach(t.living, t.height);
            for (int i = 0; i < hangers.length; i++) {
                Tree o = hangers[i];
                int dx = x - o.x, dz = z - o.z;
                float d = (dx * dx + dz * dz) / hangerReach[i];
                if (d < own || d == own && o != t && (o.x < t.x || o.x == t.x && o.z < t.z)) return false;
            }
            return true;
        }

        /** The trees with lianas or beards that may reach into the chunk, and how far each does. */
        private Tree[] hangers;
        private float[] hangerReach;

        /**
         * A dead tree. Most stand, in all stages from full of twigs to a stub, and lean more the longer they stand. What
         * a burn, a storm or a slide killed is told by the disturbance field: burnt stems fall with a half-life of five
         * to six years, a storm uproots or snaps, and what an avalanche leaves are stubs. Trees that sprout from the
         * stump send up new shoots at the foot.
         */
        private boolean dead(Tree t, int x, int y, int z, int k) {
            int salt = t.layer * 16;
            float u0 = u(seed, x, z, 611), u1 = u(seed, x, z, 612), u2 = u(seed, x, z, 613), u3 = u(seed, x, z, 614);
            float radius = t.living.trunkRadius(t.height, plan.stand), angle = 6.2831853f * u3, rot = u1;
            LivingWood own = LivingWood.get(t.living.wood), grey = LivingWood.get("weathered");
            if (t.dead && u(seed, x, z, 619) >= WorldDeadwood.remnants()) return false;
            plan.dead = true;
            boolean lies = false, thrown = false, wet = f.w[k] > 0.9f, sprouts = SPROUTS.contains(t.living.wood) && u2 < 0.6f;
            plan.decay = 0.08f + 0.8f * u0 * u0;
            if (t.dead) {
                var s = DisturbanceHooks.sample(seed, x, z);
                int c = s == null ? 0 : s.idx(x, z);
                if (s == null || s.type[c] == DisturbanceField.NONE) return false;
                int age = s.age[c];
                float wind = (s.dir[c] & 0xFF) * (6.2831853f / 256f);
                switch (s.type[c]) {
                    case DisturbanceField.BURN -> {
                        if (age >= 45) return false;
                        plan.charred = age < 7;
                        plan.decay = Math.min(1f, 0.3f + 0.03f * age + 0.2f * u2);
                        plan.broken = t.height * (0.65f + 0.4f * u1);
                        rot = Math.min(1f, age / 35f);
                        if (u0 >= Math.exp(-age / 8.0)) {
                            if (age < 3) return false;
                            lies = true;
                            angle = (u2 < 0.5f && !Float.isNaN(s.down[c]) ? s.down[c] : wind) + 0.7f * (2f * u1 - 1f);
                        }
                    }
                    case DisturbanceField.WINDTHROW -> {
                        lies = true;
                        angle = wind + 0.35f * (u1 + u2 - 1f);
                        rot = Math.min(1f, age / 45f);
                        thrown = u0 >= 0.3f;
                        if (!thrown) {
                            // snapped: the stub stays, the stem lies downwind of it
                            plan.decay = 0.9f;
                            plan.broken = 1f + 3f * u1;
                            LivingTreePlacer.place(level, plan, others);
                        }
                    }
                    case DisturbanceField.CHUTE -> {
                        if (u0 > 0.45f) return false;
                        plan.decay = 0.9f;
                        plan.broken = 1f + 3f * u1;
                    }
                    default -> {
                        if (u0 > 0.5f) return false;
                        lies = true;
                    }
                }
            } else {
                boolean moth = WorldDeadwood.version() == WorldDeadwood.STANDS && f.biome[k] == TDBiome.MOTH_KILLED_BIRCH_WOODLAND;
                if (moth) {
                    // the caterpillars came a few to some twenty summers ago; the first stems have gone over
                    plan.decay = 0.06f + 0.5f * u0;
                    lies = u1 < 0.22f;
                    sprouts = u2 < 0.75f;
                } else {
                    // still plainly a tree: with its limbs, or with most of its stem under a broken top
                    plan.decay = 0.06f + 0.36f * u0;
                    if (WorldDeadwood.version() == WorldDeadwood.FEW && f.biome[k] == TDBiome.MOTH_KILLED_BIRCH_WOODLAND) {
                        plan.dead = false;
                        plan.decay = 0f;
                        plan.thin = 0.3f + 0.3f * u0;
                    }
                }
                if (plan.decay > 0.3f) plan.broken = t.height * (moth ? 1.2f - 0.9f * plan.decay * (0.6f + 0.6f * u2) : 0.92f - 0.3f * u2);
                rot = u2;
            }
            // birch bark outlasts the wood under it; the others lose it from the top
            plan.bark = t.living.wood.equals("birch") ? 1.15f - 0.5f * plan.decay : 1.05f - 1.5f * plan.decay;
            boolean ok;
            if (lies) {
                LivingWood w = plan.charred ? LivingWood.get("charred") : rot > 0.55f && !t.living.wood.equals("birch") ? grey : own;
                int gx = thrown || t.snag ? x : x + (int) Math.round(2 * Math.cos(angle)), gz = thrown || t.snag ? z : z + (int) Math.round(2 * Math.sin(angle));
                ok = lay(w, gx, gz, angle, 0.8f * t.height, radius, rot, thrown, rot > 0.35f && wet, hash(seed, x, z, salt + 13));
            } else ok = LivingTreePlacer.place(level, plan, others);
            if (COUNT && ok) tab("D|" + f.biome[k].path + "|" + (lies ? "lying" : plan.thin > 0f ? "thin" : "standing") + "|" + t.sp.id);
            if (ok && sprouts && !plan.charred) shoots(t, x, z);
            return ok;
        }

        /** Lays a stem within reach of this chunk. */
        private boolean lay(LivingWood wood, int x, int z, float angle, float length, float radius, float rot, boolean roots, boolean mossy, long h) {
            int y = groundY(x, z);
            if (y == NO_GROUND || waterDepth(x, y, z) > 0) return false;
            // it may lie into the next chunk, not further
            float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
            float mx = cos > 0 ? (cx + 30 - x) / cos : cos < 0 ? (cx - 15 - x) / cos : 99f, mz = sin > 0 ? (cz + 30 - z) / sin : sin < 0 ? (cz - 15 - z) / sin : 99f;
            length = Math.min(length, Math.min(mx, mz) - 1f);
            if (town) for (float d = 0; d <= length; d += 1.5f) if (SettlementVeto.vetoed(x + Math.round(cos * d), z + Math.round(sin * d), false)) return false;
            return LivingTreePlacer.fallen(level, new BlockPos(x, y, z), wood, angle, length, radius, rot, roots, mossy, h,
                    LivingTreePlacer.round((gx, gz) -> f.inside(gx, gz) ? groundY(gx, gz) : NO_GROUND, cx, cz));
        }

        /** Woods whose trees sprout again from the stump. */
        private static final java.util.Set<String> SPROUTS = java.util.Set.of("birch", "oak", "stripped_birch", "acacia", "stripped_mangrove");

        /** New stems at the foot of a dead one. */
        private void shoots(Tree t, int x, int z) {
            int n = 1 + (int) (2.4f * u(seed, x, z, 615));
            for (int i = 0; i < n; i++) {
                int ox = x + (int) (3 * u(seed, x, z, 616 + i)) - 1, oz = z + (int) (3 * u(seed, x, z, 626 + i)) - 1;
                if (ox == x && oz == z) continue;
                int oy = groundY(ox, oz);
                BlockPos p = new BlockPos(ox, oy, oz);
                if (oy == NO_GROUND || caves && CaveWays.trunk(ox, oz) || !level.getBlockState(mp.set(ox, oy - 1, oz)).is(BlockTags.SUBSTRATE_OVERWORLD)) continue;
                float years = 4f + 10f * u(seed, ox, oz, 636), full = t.full * (0.7f + 0.3f * u(seed, ox, oz, 637)), h = TreeLife.heightAt(t.living, years, full);
                float close = plan.stand;
                plan.reset();
                plan.stand = close;
                plan.form = t.living;
                plan.seed = hash(seed, ox, oz, 638);
                plan.foot = p;
                plan.height = Math.max(1.5f, h);
                plan.ground = this::groundY;
                if (LivingTreePlacer.place(level, plan, others)) LivingTrees.add(level, p, t.sp.id, t.living, plan.seed, years, full, plan.height, 0);
            }
        }

        // ------------------------------------------------------------------ woody layers

        private void decideWoody() {
            int x0 = cx - dm, z0 = cz - dm, x1 = cx + 15 + dm, z1 = cz + 15 + dm;
            // emergent, canopy, understory and shrubs: one candidate per cell
            grid(GE, JE, L_E, x0, z0, x1, z1);
            grid(GC, JC, L_C, x0, z0, x1, z1);
            grid(GU, JU, L_U, x0, z0, x1, z1);
        }

        private void grid(int g, int j, int layer, int x0, int z0, int x1, int z1) {
            int i0, i1, k0, k1;
            if (j < 0) {
                i0 = Math.floorDiv(x0, g);
                i1 = Math.floorDiv(x1, g);
                k0 = Math.floorDiv(z0, g);
                k1 = Math.floorDiv(z1, g);
            } else {
                i0 = Math.floorDiv(x0 - j - g / 2, g);
                i1 = Math.floorDiv(x1 + j, g);
                k0 = Math.floorDiv(z0 - j - g / 2, g);
                k1 = Math.floorDiv(z1 + j, g);
            }
            for (int cj = k0; cj <= k1; cj++) {
                for (int ci = i0; ci <= i1; ci++) {
                    // the cell's candidate, and (emergent and canopy grids) a second one for the tree that stood
                    // there before a burn or windthrow, at its own place in the cell
                    for (int pass = 0; pass < (layer == L_U ? 1 : 2); pass++) {
                        int sx = pass == 0 ? layer * 16 + 1 : layer * 16 + 12, sz = pass == 0 ? layer * 16 + 2 : layer * 16 + 15;
                        int x, z;
                        if (j < 0) {
                            x = ci * g + (int) Math.floorMod(hash(seed, ci, cj, sx), (long) g);
                            z = cj * g + (int) Math.floorMod(hash(seed, ci, cj, sz), (long) g);
                        } else {
                            x = ci * g + g / 2 + (int) Math.floorMod(hash(seed, ci, cj, sx), 2L * j + 1) - j;
                            z = cj * g + g / 2 + (int) Math.floorMod(hash(seed, ci, cj, sz), 2L * j + 1) - j;
                        }
                        if (x < x0 || x > x1 || z < z0 || z > z1) continue;
                        Tree t = pass == 1 ? decidePre(layer, x, z) : switch (layer) {
                            case L_E -> decideE(x, z);
                            case L_C -> decideC(x, z);
                            default -> decideUS(x, z);
                        };
                        if (t != null) trees.add(t);
                    }
                }
            }
        }

        /** Emergents (the giants above the canopy) stand in stands old enough to have grown them. */
        private Tree decideE(int x, int z) {
            if (spE.isEmpty()) return null;
            int k = stand(x, z);
            float age = sAge[k];
            float p = 0.75f * coverE(k) * smooth(20f, 100f, age);
            if (u(seed, x, z, L_E * 16 + 3) >= p) return null;
            succession(sLight[k], age, sKind[k] == K_BURN);
            Species s = pick(spE, x, z, k, u(seed, x, z, L_E * 16 + 4), 2.5f);
            noSuccession();
            if (s == null) return null;
            return finish(s, x, z, k, L_E, age, sKind[k] != K_GAP, false);
        }

        private Tree decideC(int x, int z) {
            if (spC.isEmpty()) return null;
            float c = coverCEff(x, z);
            if (c <= 0.005f) return null;
            int k = stand(x, z);
            float age = sAge[k];
            float amp = 0.25f + 0.75f * (1f - c);
            float p = clamp(c * density(age) * (1f + amp * nz(CLUMP, x, z, 0f)), 0f, 0.97f);
            if (u(seed, x, z, L_C * 16 + 3) >= p) return null;
            succession(sLight[k], age, sKind[k] == K_BURN);
            Species s = pick(spC, x, z, k, u(seed, x, z, L_C * 16 + 4), 2.5f);
            noSuccession();
            if (s == null) return null;
            return finish(s, x, z, k, L_C, age, sKind[k] != K_GAP, false);
        }

        /**
         * A tree of the stand that stood before a burn or windthrow (the first decades after it only): decided as
         * that stand was, and kept as a dead remnant where the disturbance veto will remove it (it then leaves a
         * snag or a fallen log of its species and size: charred in a fresh burn), else as a survivor.
         */
        private Tree decidePre(int layer, int x, int z) {
            List<Species> list = layer == L_E ? spE : spC;
            if (list.isEmpty()) return null;
            int k = stand(x, z);
            byte kind = sKind[k];
            if (kind == K_GAP || sEvent[k] >= (kind == K_BURN ? PRE_BURN : PRE_WIND)) return null;
            float age = sPre[k];
            float p = layer == L_E ? 0.75f * coverE(k) * smooth(20f, 100f, age)
                    : clamp(coverCEff(x, z) * density(age), 0f, 0.97f);
            if (u(seed, x, z, layer * 16 + 13) >= p) return null;
            succession(sPreLight[k], age, false);
            Species s = pick(list, x, z, k, u(seed, x, z, layer * 16 + 14), 2.5f);
            noSuccession();
            if (s == null) return null;
            return finish(s, x, z, k, layer, age, false, DisturbanceHooks.wouldVeto(seed, x, z));
        }

        private Tree decideUS(int x, int z) {
            if (spUS.isEmpty()) return null;
            int k = stand(x, z);
            // the canopy the stand carries at its age: open in young gaps and burns, where shrubs take the light
            float canopy = coverCEff(x, z) * Math.min(1f, density(sAge[k]));
            float lbar = 1f - 0.85f * canopy;
            float edge = 4f * canopy * (1f - canopy);
            float site = siteS(f, k);
            if (site <= 0f) return null;
            float best = 0f;
            site *= zBlend(zones.shrub, k);
            if (site <= 0f) return null;
            for (Species s : spUS) {
                float sc = suit(s, k);
                if (sc <= 0f) continue;
                float v = s.cover * gCover(sc) * s.light(lbar);
                if (s.shrubEdge) v *= 1f + 1.5f * edge;
                if (s.layer == Layer.U) v *= 0.6f;
                best = Math.max(best, v);
            }
            // under a closed canopy shrubs stay scattered (light-limited, browsed): the forest floor stays walkable
            // (shrublands too: a third of the cells at most, so thickets keep gaps to walk through)
            float p = clamp(best * site * (1f - 0.75f * canopy) * (0.85f + 0.3f * nz(CLUMP, x, z, 57f)), 0f, 0.34f);
            if (u(seed, x, z, L_U * 16 + 3) >= p) return null;
            Species s = pick(spUS, x, z, k, u(seed, x, z, L_U * 16 + 4), 2f);
            if (s == null) return null;
            return finish(s, x, z, k, s.layer == Layer.U ? L_U : L_S, sAge[k], false, false);
        }

        private float reach(Species s, int k) {
            return FloraFeature.reach(s, f, k);
        }

        /**
         * Size class, form, crown and death of a tree whose species is decided, from the age of its stand: the
         * development age (stand age times the site's growth, 0.55-1, times a spread of +-25 % between the trees
         * of one cohort, as dominance sorts them) makes it young below {@link #DEV_SMALL}, mature, and from
         * {@link #DEV_OLD} more and more often an old-growth form (the size classes of FORMIND and SORTIE-ND,
         * reduced to the three forms of the catalogue). Snags: stress (cold limit, poor site) and senescence in old
         * stands. {@code exempt}: a tree of the young cohort of a burn or windthrow; {@code dead}: a remnant of the
         * stand before it.
         */
        private Tree finish(Species s, int x, int z, int k, int layer, float age, boolean exempt, boolean dead) {
            float sc = Math.min(1f, suit(s, k) / Math.max(0.05f, zAllow(s, k)));
            float vCold = coldVigour(s, k);
            int salt = layer * 16;
            Form[] forms;
            int cls;
            float radius = s.crown;
            boolean tree = layer != L_S;
            // tree size: the zone's limit (forest-tundra, krummholz and elfin belts grow stunted trees only), and
            // everywhere the summer warmth at the tree line itself
            float size = tree ? zBlend(zones.size, k) : 3f;
            if (tree && f.tMax[k] < TREELINE_STUNT) size = Math.min(size, 1f);
            float reach = tree ? reach(s, k) : 1f;
            if (tree && size < 0.5f) return null;
            if (tree && size < 1.5f) {
                if (layer == L_E) return null;
                forms = s.cold.length > 0 ? s.cold : s.small;
                cls = 0;
                radius = Math.max(1f, radius - 1f);
            } else if ((vCold < 0.5f || lives && reach < 0.45f) && s.cold.length > 0) {
                forms = s.cold;
                cls = 0;
                radius = Math.max(1f, radius - 1f);
            } else {
                float dev = age * (0.55f + 0.45f * sc) * (0.75f + 0.5f * u(seed, x, z, salt + 5));
                float pOld = smooth(DEV_OLD, 1.8f * DEV_OLD, dev) * (0.35f + 0.65f * sc);
                // emergents stand only in the zones with giants: a third of them old growth on good sites
                if (layer == L_E) pOld = (0.1f + 0.25f * sc) * smooth(0.5f * DEV_OLD, DEV_OLD, dev);
                if (size < 2.5f) pOld = 0f;
                if ((s.oldOnly && size >= 2.5f) || u(seed, x, z, salt + 12) < pOld) {
                    forms = s.old;
                    cls = 3;
                    radius += 1f;
                } else if (dev < DEV_SMALL) {
                    forms = s.small;
                    cls = 1;
                    radius = Math.max(1f, radius - 1f);
                } else {
                    forms = s.mature;
                    cls = 2;
                }
            }
            if (forms.length == 0) return null;
            Form form = forms[(int) Math.floorMod(hash(seed, x, z, salt + 6), (long) forms.length)];
            // trunks two blocks wide are the giants of old-growth forest: a minority even there, and only in the
            // zones that have them (elsewhere the tree grows in its ordinary form, or not at all)
            Placer pl = res == null ? null : res.forms.get(form);
            if (pl != null && pl.wideTrunk() && !(lives && living(form) != null && cls != 3)) {
                // (the emergent layer is already thinned by the zone's share of giants)
                if (layer != L_E && u(seed, x, z, salt + 11) >= 0.5f * zBlend(zones.giant, k)) {
                    if (forms == s.mature || s.mature.length == 0) return null;
                    forms = s.mature;
                    cls = 2;
                    form = forms[(int) Math.floorMod(hash(seed, x, z, salt + 6), (long) forms.length)];
                    pl = res == null ? null : res.forms.get(form);
                    if (pl != null && pl.wideTrunk()) return null;
                    radius = s.crown;
                }
            }
            TreeForm lf = lives ? living(form) : null;
            float height = 0f, full = 0f, years = 0f;
            if (lf != null) {
                // height by age (Chapman-Richards): fast in youth, levelling off at the site's height
                float dev = age * (0.55f + 0.45f * sc) * (0.75f + 0.5f * u(seed, x, z, salt + 5));
                full = lf.hLo + (lf.hHi - lf.hLo) * (0.7f * u(seed, x, z, salt + 3) + 0.3f * sc);
                full *= 0.72f + 0.28f * Math.min(vCold, sc);
                if (cls != 0) full *= reach;
                // shrubs, understory trees and the stunted trees of the cold limit are as old as they are high
                years = cls == 0 || layer == L_S || layer == L_U ? lf.years * (0.45f + 0.55f * Math.min(1f, dev / 20f)) : Math.max(dev, 4f);
                // and at the cold limit they are of every age: they come up one by one, in good years
                if (cls == 0 && tree) years *= 0.3f + 0.7f * u(seed, x, z, salt);
                height = Math.max(Math.min(2f, full), TreeLife.heightAt(lf, years, full));
                radius = Math.max(0.6f, lf.crown(height, 0.5f * (lf.radiusOpen + lf.radiusForest)));
            }
            boolean snag = false;
            if ((layer == L_C || layer == L_E) && !dead) {
                float pSnag = switch (WorldDeadwood.version()) {
                    case WorldDeadwood.BEFORE -> 0.02f + 0.1f * (1f - Math.min(vCold, sc)) + 0.06f * smooth(150f, 350f, age);
                    case WorldDeadwood.NONE -> 0f;
                    // one in fourteen in old forest, a little more where the site is hard; none in young stands
                    default -> 0.07f * smooth(80f, 220f, age) + 0.02f * (1f - Math.min(vCold, sc)) * smooth(60f, 120f, age);
                };
                // autumnal moths: whole slopes die back, with patches that were spared
                if (WorldDeadwood.version() == WorldDeadwood.STANDS && f.biome[k] == TDBiome.MOTH_KILLED_BIRCH_WOODLAND) {
                    pSnag = clamp(0.72f + 0.5f * nz(CLUMP, x >> 1, z >> 1, 91f), 0.25f, 0.95f);
                } else if (WorldDeadwood.version() == WorldDeadwood.FEW && f.biome[k] == TDBiome.MOTH_KILLED_BIRCH_WOODLAND) {
                    // here the moths only left a sick tree with a thin crown now and then
                    pSnag = Math.max(pSnag, 0.1f);
                }
                snag = u(seed, x, z, salt + 7) < pSnag;
            }
            return new Tree(x, z, s, form, layer, radius, snag || dead ? 0.1f : s.opacity, snag, dead, exempt && !snag, age, cls, lf, height, full, years);
        }

        /**
         * Self-thinning: a canopy or emergent tree whose trunk stands well inside the crown of a bigger (or, at equal
         * size, older-ranked) neighbour is not grown. Decided against the candidates only (Matern type II), so the
         * answer does not depend on the chunk: every candidate within reach (at most {@link #DM}) is in the window.
         * The thinned trees still count in the light map; their shade lies mostly under the crown that won.
         */
        private boolean thinned(Tree t) {
            if (t.snag && WorldDeadwood.version() == WorldDeadwood.BEFORE || t.dead || (t.layer != L_C && t.layer != L_E)) return false;
            float rankT = rank(t);
            for (Tree o : trees) {
                if (o == t || o.snag || o.dead || (o.layer != L_C && o.layer != L_E)) continue;
                int dx = o.x - t.x, dz = o.z - t.z;
                float reach = Math.min(DM, THIN * (o.radius + t.radius));
                if (dx * dx + dz * dz >= reach * reach) continue;
                if (rank(o) > rankT) return true;
            }
            return false;
        }

        private float rank(Tree t) {
            return (t.layer == L_E ? 100f : 0f) + t.radius + 0.5f * u(seed, t.x, t.z, t.layer * 16 + 10);
        }

        /** Light reaching the ground of each column of the chunk under the decided crowns. */
        private void lightMap() {
            java.util.Arrays.fill(light, 1f);
            for (Tree t : trees) {
                if (t.layer == L_S || t.opacity <= 0f) continue;
                int r = (int) Math.ceil(t.radius);
                float r2 = (t.radius + 0.5f) * (t.radius + 0.5f);
                float keep = 1f - 0.85f * t.opacity;
                for (int dz = -r; dz <= r; dz++) {
                    int z = t.z + dz;
                    if (z < cz || z >= cz + 16) continue;
                    for (int dx = -r; dx <= r; dx++) {
                        int x = t.x + dx;
                        if (x < cx || x >= cx + 16 || dx * dx + dz * dz > r2) continue;
                        light[((z - cz) << 4) | (x - cx)] *= keep;
                    }
                }
            }
        }

        // ------------------------------------------------------------------ placing

        /**
         * The block above the ground of a column, found down from the live ocean-floor heightmap past leaves,
         * plants and snow (so plants land on dunes and boulders placed earlier); {@link #NO_GROUND} under a trunk
         * (worlds reach far below y 0 at large scales, so no negative sentinel).
         */
        private int groundY(int x, int z) {
            if (x < cx || z < cz || x > cx + 15 || z > cz + 15) {
                // the pools of the next chunk may be dug already or not: stilts and roots of a tree here end at their water either way
                int y = SurfacePoolsFeature.undug(level, x, z, NO_GROUND);
                if (y != NO_GROUND) return y;
            }
            int y = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) - 1;
            // start below tall crowns: the ground lies near the tile's ground (boulders, dunes and the relief raise
            // it a few blocks at most); a column whose ground stands higher is found inside solid and skipped
            if (f.inside(x, z)) y = Math.min(y, f.ground[f.k(x, z)] + 12);
            int min = level.getMinY(), root = NO_GROUND;
            for (; y > min; y--) {
                BlockState s = level.getBlockState(mp.set(x, y, z));
                if (s.isAir()) continue;
                if (s.getBlock() instanceof LivingWoodBlock) {
                    // a root that took the place of the soil: another tree finds the ground as it was
                    if (root == NO_GROUND && y < (f.inside(x, z) ? f.ground[f.k(x, z)] + 1 : SurfacePoolsFeature.ground(x, z, y)) && !SurfacePoolsFeature.wanted(level, x, z)) root = y + 1;
                    continue;
                }
                if (s.is(BlockTags.LOGS)) return NO_GROUND;
                if (s.is(BlockTags.LEAVES)) continue;
                // (canes and azaleas count as solid; they may be there already or not)
                if (lives && (s.is(Blocks.BAMBOO) || s.getBlock() instanceof VegetationBlock) && !(s.getBlock() instanceof DoublePlantBlock)) continue;
                if (!s.isSolid()) {
                    if (s.getBlock() instanceof DoublePlantBlock || s.getBlock() instanceof VineBlock) tidy(s, x, y, z);
                    continue;
                }
                return root != NO_GROUND ? root : y + 1;
            }
            return NO_GROUND;
        }

        /**
         * A tall plant cut in half by a crown, or a vine whose support a crown replaced, is taken away (flora
         * trees skip vanilla's shape update round the tree: {@link #GROWING}).
         */
        private void tidy(BlockState s, int x, int y, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockState t = Block.updateFromNeighbourShapes(s, level, pos);
            if (t != s) level.setBlock(pos, t, Block.UPDATE_CLIENTS);
        }

        /** Water standing on the ground at y (blocks). */
        private int waterDepth(int x, int y, int z) {
            int d = 0;
            while (d < 8 && !level.getBlockState(mp.set(x, y + d, z)).getFluidState().isEmpty()) d++;
            return d;
        }

        /** Whether dry ground that is no part of a river's channel lies within two blocks, by the terrain's tiles. */
        private boolean byBank(int x, int z) {
            int shore = HeightConverter.convertToMinecraftHeight((short) 0) - 1;
            for (int dz = -2; dz <= 2; dz++)
                for (int dx = -2; dx <= 2; dx++) {
                    if (!f.inside(x + dx, z + dz)) continue;
                    int k = f.k(x + dx, z + dz);
                    if (f.waterTop[k] == Integer.MIN_VALUE && f.ground[k] >= shore && !RiverWater.inChannel(x + dx, z + dz)) return true;
                }
            return false;
        }

        private static String groundClass(BlockState s) {
            if (s.is(BlockTags.SAND)) return "sand";
            if (s.is(Blocks.GRAVEL) || s.is(Blocks.SUSPICIOUS_GRAVEL)) return "gravel";
            if (s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.POWDER_SNOW) || s.is(BlockTags.ICE)) return "snow";
            if (s.is(Blocks.MUD) || s.is(Blocks.MUDDY_MANGROVE_ROOTS) || s.is(Blocks.CLAY)) return "mud";
            // (a root took the place of soil)
            if (s.is(BlockTags.SUBSTRATE_OVERWORLD) || s.is(Blocks.PACKED_MUD) || s.is(Blocks.FARMLAND) || s.getBlock() instanceof LivingWoodBlock) return "soil";
            // anything else that is solid is hard ground: stone of every kind, terracotta, sandstone, ores, lava rock
            return "rock";
        }

        final java.util.Map<String, Integer> why = new java.util.TreeMap<>();

        /** Settlements, their fields or roads lie in or close round the chunk. */
        private boolean town;
        /** A way into a cave runs near. */
        private boolean caves;

        private boolean placeWoody(Tree t) {
            int x = t.x, z = t.z;
            int y = groundY(x, z);
            if (y == NO_GROUND) { if (DBG) { int hh = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z); BlockState bs = level.getBlockState(new BlockPos(x, hh - 1, z)); why.merge("noground-" + bs.getBlock(), 1, Integer::sum); } return false; }
            int depth = waterDepth(x, y, z);
            if (depth > t.sp.maxWater) { if (DBG) why.merge("water", 1, Integer::sum); return false; }
            // (in a river's channel only what can stand in water, and in the water only by the bank)
            if (RiverWater.inChannel(x, z) && (t.sp.maxWater == 0 || depth > 0 && !byBank(x, z))) { if (DBG) why.merge("river", 1, Integer::sum); return false; }
            BlockState below = level.getBlockState(mp.set(x, y - 1, z));
            String ground = groundClass(below);
            float keep = t.sp.keep(ground);
            if (keep < 1f && u(seed, x, z, t.layer * 16 + 8) >= keep) { if (DBG) why.merge("keep-" + ground, 1, Integer::sum); return false; }
            // trees and large shrubs need soil and ground that is not steep, judged over the neighbourhood: a
            // terraced slope is steep although each of its steps is flat, and a pocket of soil among bare rock
            // carries no tree. Only the pines and junipers of rock (keep=rock:0.9 and more) stand on flat rock.
            boolean big = t.layer != L_S || t.radius >= 2f;
            if (big) {
                boolean rockTree = t.sp.keep.getOrDefault("rock", 0f) >= 0.9f;
                boolean hard = ground.equals("rock") || ground.equals("gravel");
                int range = relief(x, z, 3);
                if (hard && !(rockTree && range <= 2)) { if (DBG) why.merge("hard-ground", 1, Integer::sum); return false; }
                if (range > (t.layer == L_S ? MAX_RELIEF + 1 : MAX_RELIEF)) { if (DBG) why.merge("steep", 1, Integer::sum); return false; }
                if (!rockTree && rockAround(x, z) > 8) { if (DBG) why.merge("rocky", 1, Integer::sum); return false; }
            }
            if (t.living != null) {
                boolean ok = placeLiving(t, x, y, z);
                if (ok) tidyUnder(t);
                return ok;
            }
            Placer p;
            if (t.snag) p = res.configured.get("snag");
            else p = res.forms.get(t.form);
            if (p == null) { if (DBG) why.merge("noplacer-" + t.form.id(), 1, Integer::sum); return false; }
            RandomSource r = new XoroshiroRandomSource(hash(seed, x, z, t.layer * 16 + 9));
            BlockPos pos = new BlockPos(x, y, z);
            if (p.wideTrunk() && !t.snag) {
                // a trunk two blocks wide stands on four columns: level ground only (one block higher is grown
                // into), so that no corner of it hangs over a step
                if (relief(x, z, 3) > MAX_RELIEF - 1) { if (DBG) why.merge("steep-wide", 1, Integer::sum); return false; }
                for (int i = 1; i < 4; i++) {
                    int ox = x + (i & 1), oz = z + (i >> 1);
                    int oy = groundY(ox, oz);
                    if (oy == NO_GROUND || oy < y || oy > y + 1
                            || !groundClass(level.getBlockState(mp.set(ox, oy - 1, oz))).equals("soil")) {
                        if (DBG) why.merge("uneven-wide", 1, Integer::sum);
                        return false;
                    }
                }
            }
            if (p.squareTrunk() && !t.snag) clearTrunkPath(x, y, z);
            boolean[] growing = GROWING.get();
            growing[0] = true;
            if (t.exempt) DisturbanceHooks.exempt(true);
            boolean ok;
            try {
                ok = grow(t, p, r, pos, x, y, z);
            } catch (RuntimeException e) {
                // one tree whose feature fails (a decorator of another mod's making, say) must not cost the chunk
                // the rest of its plants; what it placed so far stays
                if (GROW_ERRORS.incrementAndGet() <= 5) LOG.warn("Terrain Diffusion: plants by species: {} failed at {} {} {}", t.form.id(), x, y, z, e);
                ok = true;
            } finally {
                growing[0] = false;
                if (t.exempt) DisturbanceHooks.exempt(false);
            }
            if (ok) tidyUnder(t);
            if (DBG && ok) {
                int k = f.k(x, z);
                tab("W|" + f.biome[k] + "|" + t.layer + "|" + t.sp.id + "|" + (t.snag ? "snag" : t.form.id()) + "|"
                        + (p.wideTrunk() && !t.snag ? 2 : 1) + "|" + ground + "|" + relief(x, z, 3) + "|" + f.zoneMix[k]);
            }
            return ok;
        }

        /**
         * Columns of bare rock or gravel among the 25 round (x, z), read at the tile's ground height (the trunk
         * may stand in the chunk's last column: the columns beyond belong to chunks whose surface is built).
         */
        private int rockAround(int x, int z) {
            int n = 0;
            for (int dz = -2; dz <= 2; dz++) {
                for (int dx = -2; dx <= 2; dx++) {
                    if ((dx == 0 && dz == 0) || !f.inside(x + dx, z + dz)) continue;
                    BlockState s = level.getBlockState(mp.set(x + dx, f.ground[f.k(x + dx, z + dz)], z + dz));
                    if (!s.isSolid() || s.is(BlockTags.LOGS) || s.is(BlockTags.LEAVES)) continue;
                    String c = groundClass(s);
                    if ((c.equals("rock") || c.equals("gravel")) && !otherPool(x + dx, z + dz)) n++;
                }
            }
            return n;
        }

        /** Height range (blocks) of the tile's ground within {@code r} columns of (x, z). */
        private int relief(int x, int z, int r) {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (!f.inside(x + dx, z + dz)) continue;
                    int g = f.ground[f.k(x + dx, z + dz)];
                    if (g < lo) lo = g;
                    if (g > hi) hi = g;
                }
            }
            return hi - lo;
        }

        /**
         * Low branches of the new crown may have cut tall plants in half or taken a vine's support in a
         * neighbouring chunk already planted: the plants near the ground there are tidied (this chunk's own columns
         * are tidied by the ground scan, which runs after the trees).
         */
        private void tidyUnder(Tree t) {
            int r = (int) Math.ceil(t.radius) + 2;
            if (t.x - r >= cx && t.x + r < cx + 16 && t.z - r >= cz && t.z + r < cz + 16) return;
            for (int z = t.z - r; z <= t.z + r; z++) {
                boolean rowIn = z >= cz && z < cz + 16;
                for (int x = t.x - r; x <= t.x + r; x++) {
                    if ((rowIn && x >= cx && x < cx + 16) || !f.inside(x, z)) continue;
                    int g = f.ground[f.k(x, z)];
                    for (int y = g - 1; y <= g + 5; y++) {
                        BlockState s = level.getBlockState(mp.set(x, y, z));
                        if (s.getBlock() instanceof DoublePlantBlock || s.getBlock() instanceof VineBlock) tidy(s, x, y, z);
                    }
                }
            }
        }

        /**
         * A 2x2 (dark oak style) trunk skips a whole layer where its corner holds anything but air or leaves, which
         * left crowns standing on a two-block stub when a vine or tall plant (hanging from or planted under a
         * neighbouring crown) was in the way. Soft plants on the corner column and on the columns the trunk may bend
         * to (two blocks along each axis) are cleared first; the trunk itself replaces them anyway.
         */
        private void clearTrunkPath(int x, int y, int z) {
            int[][] cols = {{0, 0}, {1, 0}, {2, 0}, {-1, 0}, {-2, 0}, {0, 1}, {0, 2}, {0, -1}, {0, -2}};
            for (int[] c : cols) {
                int px = x + c[0], pz = z + c[1];
                int h = c[0] == 0 && c[1] == 0 ? 0 : 4;  // the trunk bends only in its upper part
                for (int i = h; i < 16; i++) {
                    BlockState s = level.getBlockState(mp.set(px, y + i, pz));
                    if (s.isAir() || s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || !s.getFluidState().isEmpty() || !s.canBeReplaced()) continue;
                    if (s.getBlock() instanceof DoublePlantBlock) {
                        BlockPos o = s.getValue(DoublePlantBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                                ? mp.above() : mp.below();
                        if (level.getBlockState(o).getBlock() == s.getBlock()) level.setBlock(o, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                    level.setBlock(mp.set(px, y + i, pz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }

        /**
         * A forking trunk that starts to lean in its first block, or whose first blocks were refused (a step in the
         * ground, a neighbour's trunk), leaves its fork hanging in the air; a bending trunk that bends in its first
         * block stands beside its base, over a dip or a neighbour's crown; a 2x2 trunk can leave a corner over a dip.
         * Only the lowest {@code layers} are looked at, so that the branches of a giant are left alone. Every log of such a tree with no log
         * under it or diagonally under it gets a stem down to the ground.
         */
        private void prop(Placer p, int x, int y, int z) {
            if (p.forkTrunk()) propForks(x, y, z, 8);
            else if (p.bendTrunk()) propForks(x, y, z, 3);
            else if (p.wideTrunk()) propForks(x, y, z, 1);
        }

        private void propForks(int x, int y, int z, int layers) {
            for (int dy = 0; dy <= layers; dy++) {
                for (int dz = -4; dz <= 4; dz++) {
                    for (int dx = -4; dx <= 4; dx++) {
                        int px = x + dx, pz = z + dz;
                        if (!f.inside(px, pz)) continue;
                        BlockState s = level.getBlockState(mp.set(px, y + dy, pz));
                        if (!s.is(BlockTags.LOGS)) continue;
                        boolean held = false;
                        for (int oz = -1; oz <= 1 && !held; oz++) {
                            for (int ox = -1; ox <= 1 && !held; ox++) {
                                BlockState b = level.getBlockState(mp.set(px + ox, y + dy - 1, pz + oz));
                                held = b.is(BlockTags.LOGS) || (ox == 0 && oz == 0 && b.isSolid() && !b.is(BlockTags.LEAVES));
                            }
                        }
                        if (held) continue;
                        int depth = 1;
                        while (depth <= 6) {
                            BlockState b = level.getBlockState(mp.set(px, y + dy - depth, pz));
                            if (b.is(BlockTags.LOGS) || (b.isSolid() && !b.is(BlockTags.LEAVES))) break;
                            depth++;
                        }
                        if (depth > 6) {
                            // only a fork's own stray log is taken away; low layers of other trunks are left as they are
                            if (layers == 8) level.setBlock(mp.set(px, y + dy, pz), Blocks.AIR.defaultBlockState(), 2);
                            continue;
                        }
                        BlockState log = s.hasProperty(net.minecraft.world.level.block.RotatedPillarBlock.AXIS)
                                ? s.setValue(net.minecraft.world.level.block.RotatedPillarBlock.AXIS, net.minecraft.core.Direction.Axis.Y) : s;
                        for (int i = 1; i < depth; i++) level.setBlock(mp.set(px, y + dy - i, pz), log, 2);
                    }
                }
            }
        }

        private boolean grow(Tree t, Placer p, RandomSource r, BlockPos pos, int x, int y, int z) {
            boolean ok = p.place(level, gen, r, pos);
            if (ok && !t.snag) prop(p, x, y, z);
            if (DBG && !ok) why.merge("fail-" + t.form.id() + "@" + level.getBlockState(pos.below()).getBlock(), 1, Integer::sum);
            if (t.form.cluster() && !t.snag) {
                int n = 1 + r.nextInt(3);
                for (int i = 0; i < n; i++) {
                    int ox = x + r.nextInt(5) - 2, oz = z + r.nextInt(5) - 2;
                    if (ox < cx || ox >= cx + 16 || oz < cz || oz >= cz + 16 || (ox == x && oz == z)) continue;
                    int oy = groundY(ox, oz);
                    if (oy == NO_GROUND || caves && CaveWays.trunk(ox, oz) || waterDepth(ox, oy, oz) > t.sp.maxWater) continue;
                    String g = groundClass(level.getBlockState(mp.set(ox, oy - 1, oz)));
                    if (g.equals("rock") || g.equals("gravel")) continue;
                    if (p.place(level, gen, r, new BlockPos(ox, oy, oz))) {
                        ok = true;
                        prop(p, ox, oy, oz);
                    }
                }
            }
            return ok;
        }

        private boolean deadwood() {
            boolean before = WorldDeadwood.version() == WorldDeadwood.BEFORE;
            if (WorldDeadwood.version() == WorldDeadwood.NONE) return false;
            int k = f.k(cx + 8, cz + 8);
            float c = coverC(k);
            if (c <= 0.05f) return false;
            // the gap makers: fallen trees lie in young canopy gaps (the logs of burns and windthrow are the
            // disturbance feature's remnants)
            int ks = stand(cx + 8, cz + 8);
            float fresh = sKind[ks] == K_GAP ? 1f - smooth(10f, 30f, sAge[ks]) : 0f;
            // old forest lets a big stem fall now and then; young forest has none to lose
            float lambda = before ? 0.45f * c * (1f + 2f * fresh)
                    : 0.4f * c * (1f + fresh) * smooth(70f, 180f, sKind[ks] == K_GAP ? sPre[ks] : sAge[ks]);
            boolean any = false;
            for (int i = 0; i < 2; i++) {
                if (u(seed, cx, cz, L_D * 16 + i) >= lambda / 2f) continue;
                int x = cx + 3 + (int) Math.floorMod(hash(seed, cx, cz, L_D * 16 + 4 + i), 10L);
                int z = cz + 3 + (int) Math.floorMod(hash(seed, cx, cz, L_D * 16 + 8 + i), 10L);
                int kk = f.k(x, z);
                Species s = pick(spC, x, z, kk, u(seed, x, z, L_D * 16 + 12), 2.5f);
                if (s == null) continue;
                if (town && SettlementVeto.vetoed(x, z, true) || caves && CaveWays.trunk(x, z)) continue;
                int y = groundY(x, z);
                if (y == NO_GROUND || waterDepth(x, y, z) > 0) continue;
                BlockState below = level.getBlockState(mp.set(x, y - 1, z));
                if (!below.is(BlockTags.SUBSTRATE_OVERWORLD)) continue;
                if (lives && s.mature.length > 0) {
                    TreeForm lf = living(s.mature[0]);
                    if (lf == null || lf.arch == TreeForm.Arch.PALM || lf.arch == TreeForm.Arch.CACTUS) continue;
                    float h = lf.heightMid() * (0.55f + 0.45f * u(seed, x, z, 641)), rot = u(seed, x, z, 642);
                    LivingWood w = LivingWood.get(rot > 0.6f && !lf.wood.equals("birch") ? "weathered" : lf.wood);
                    boolean ok = lay(w, x, z, 6.2831853f * u(seed, x, z, 643), 0.8f * h, lf.trunkRadius(h, closed(x, z)), rot, u(seed, x, z, 644) < 0.45f,
                            rot > 0.35f && f.w[kk] > 0.9f, hash(seed, x, z, 645));
                    if (COUNT && ok) tab("D|" + f.biome[kk].path + "|lying|" + s.id);
                    any |= ok;
                    continue;
                }
                String log = s.log == null ? "oak_log" : s.log;
                String fallen = log.contains("spruce") || log.contains("mangrove") ? "cf:minecraft:fallen_spruce_tree"
                        : log.contains("birch") ? "cf:minecraft:fallen_birch_tree"
                        : log.contains("jungle") ? "cf:minecraft:fallen_jungle_tree" : "cf:minecraft:fallen_oak_tree";
                Placer p = res.configured.get(fallen);
                if (p == null) continue;
                any |= p.place(level, gen, new XoroshiroRandomSource(hash(seed, x, z, L_D * 16 + 13)), new BlockPos(x, y, z));
            }
            return any;
        }

        // ------------------------------------------------------------------ field and ground layers, water plants

        // per-chunk state of the field and ground layers
        private int nF, nG, seaLevel;
        private float[] wF, wG, gF, gG;
        /** By species: how deep a column lies in the patch of a carpet, 0 at its border and 1 in its middle. */
        private float[] depth;
        private boolean[] cellDone;

        private boolean ground() {
            boolean any = false;
            seaLevel = level.getSeaLevel();
            nF = spF.size();
            nG = spG.size();
            wF = new float[nF];
            wG = new float[nG];
            depth = new float[FloraCatalogue.get().all.size()];
            // suitability of the field and ground species on 2x2-column cells (the climate fields are smooth at that
            // size, and so are the drifts), computed when a cell is first needed
            gF = new float[64 * nF];
            gG = new float[64 * nG];
            cellDone = new boolean[64];
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    any |= groundColumn(lx, lz);
                }
            }
            return any;
        }

        private void cellSuitability(int cell, int lx, int lz) {
            cellDone[cell] = true;
            int x = cx + (lx & ~1), z = cz + (lz & ~1), kc = f.k(x, z);
            for (int i = 0; i < nF; i++) {
                Species s = spF.get(i);
                float g = smooth(0f, 0.4f, range(f, s, kc));
                if (g > 0f && s.clump) {
                    // clonal plants (bamboo, berries, heath) grow in thickets
                    g *= CLUMPED * (0.2f + smooth(0.05f, 0.45f, nz(DRIFT, x, z, 37.7f * (s.index + 1))));
                } else if (g > 0f && s.flower) {
                    // flowers stand in drifts and thin out between them
                    g *= DRIFTED * (0.12f + smooth(0.1f, 0.6f, nz(DRIFT, x, z, 37.7f * (s.index + 1))));
                }
                gF[cell * nF + i] = g;
            }
            for (int i = 0; i < nG; i++) gG[cell * nG + i] = smooth(0f, 0.4f, range(f, spG.get(i), kc));
        }

        private boolean groundColumn(int lx, int lz) {
            int x = cx + lx, z = cz + lz, k = f.k(x, z);
            if (town && SettlementVeto.vetoed(x, z, false)) return false;
            int y = groundY(x, z);
            if (y == NO_GROUND || caves && CaveWays.on(x, y, z)) return false;
            if (town) {
                BlockState soil = level.getBlockState(mp.set(x, y - 1, z));
                if (soil.is(Blocks.FARMLAND) || soil.is(Blocks.DIRT_PATH) || SettlementVeto.laid(x, y - 1, z)) return false;
            }
            BlockPos pos = new BlockPos(x, y, z);
            BlockState at = level.getBlockState(pos);
            if (DBG) tab("col|" + f.biome[k]);
            if (!at.isAir()) {
                return !at.getFluidState().isEmpty() && water(x, y, z, k);
            }
            float l = light[(lz << 4) | lx];
            float open = 1f - 0.85f * f.rockP[k];
            boolean snowy = level.getBiome(pos).value().coldEnoughToSnow(pos, seaLevel);
            int cell = ((lz >> 1) << 3) | (lx >> 1);
            if (!cellDone[cell]) cellSuitability(cell, lx, lz);
            // saplings of the canopy species in the gaps and at the edges, where light comes through
            if (!snowy && l > 0.2f && l < 0.95f && !spC.isEmpty() && sapling(x, z, k, l, siteF(f.biome[k]) * open, pos)) return true;
            // white sand under the gaps of a heath forest, where no needle and leaf falls: half of them, in patches
            if (f.biome[k] == TDBiome.KERANGAS_HEATH_FOREST && l > 0.8f && nz(DRIFT, x, z, 61.3f) > 0f && level.getBlockState(mp.set(x, y - 1, z)).is(Blocks.PODZOL)) {
                level.setBlock(new BlockPos(x, y - 1, z), Blocks.SAND.defaultBlockState(), 2);
            }
            // where two biomes meet, their plants mingle over some blocks
            long h = hash(seed, x, z, L_F * 16 + 13);
            TDBiome b = f.biome[f.k(x + (int) (h & 7) - 3 - (int) (h >> 3 & 1), z + (int) (h >> 4 & 7) - 3 - (int) (h >> 7 & 1))];
            onSand = cover.sand(b) > 0f && level.getBlockState(mp.set(x, y - 1, z)).is(BlockTags.SAND);
            float[] c = onSand ? cover.onSand(b) : cover.of(b);
            if (c == null) return false;
            // tops and hollows of uneven ground: tussocks and moss hummocks some blocks wide, and mounds that stand in the world already
            float top = 0.5f, height = 0f, low = -1f;
            if (cover.uneven(b)) {
                height = nz(HUMMOCK, x, z, 0f) + 0.35f * Math.max(-1, Math.min(2, y - 1 - f.ground[k]));
                top = smooth(-0.45f, 0.45f, height);
                // a level mire has its own surface from the bog model (worldgen/wetland/PeatBog): hummocks, moss lawns, muddy
                // hollows; on the slopes that the model leaves alone the wettest spots are made here
                BlockState bog = PeatBog.replacesPools(b.path) ? level.getBlockState(mp.set(x, y - 1, z)) : null;
                if (bog != null && bog.is(Blocks.PODZOL)) {
                    top = low = 0.95f;
                } else if (bog != null && bog.is(Blocks.MUD)) {
                    top = 0.05f;
                    low = 0.3f;
                } else if (bog != null && bog.is(Blocks.MOSS_BLOCK)) {
                    top = low = 0.35f;
                } else if (bog != null && !snowy) {
                    int wet = hollow(x, y, z, bog);
                    if (wet == 2) return true;
                    if (wet == 1) {
                        top = 0.05f;
                        low = 0.3f;
                    }
                }
            }
            if (fieldLayer(c, x, y, z, l, snowy, open, top, cell)) return true;
            if (snowy) return false;   // no carpets on snowy ground: the snow layer must lie whole
            return groundLayer(c, x, y, z, l, open, height, low, cell);
        }

        private boolean sapling(int x, int z, int k, float l, float site, BlockPos pos) {
            float c = coverC(k);
            float gapLight = smooth(0.2f, 0.5f, l) * (1f - smooth(0.75f, 0.95f, l));
            if (c > 0.2f && u(seed, x, z, L_F * 16 + 6) < 0.035f * c * gapLight * site && !(town && SettlementVeto.vetoed(x, z, true)) && !(caves && CaveWays.trunk(x, z))) {
                // the light at the spot decides which saplings get on: pioneers in the open, shade-tolerant ones under crowns
                succession(l, StandMosaic.HORIZON, false);
                Species sp = pick(spC, x, z, k, u(seed, x, z, L_F * 16 + 7), 2.5f);
                noSuccession();
                if (sp != null && lives && sp.mature.length > 0) {
                    TreeForm lf = living(sp.mature[(int) Math.floorMod(hash(seed, x, z, 651), (long) sp.mature.length)]);
                    BlockState below = level.getBlockState(mp.set(x, pos.getY() - 1, z));
                    if (lf == null || !(below.is(BlockTags.SUBSTRATE_OVERWORLD) || sp.sandOk && below.is(BlockTags.SAND))) return false;
                    float full = lf.hLo + (lf.hHi - lf.hLo) * u(seed, x, z, 652), years = 0.02f * lf.years * u(seed, x, z, 653);
                    level.setBlock(pos, LivingBlocks.seedling.defaultBlockState().setValue(com.github.xandergos.terraindiffusionmc.trees.block.SeedlingBlock.LOOK,
                            com.github.xandergos.terraindiffusionmc.trees.block.SeedlingBlock.Look.of(lf)), 2);
                    LivingTrees.add(level, pos, sp.id, lf, hash(seed, x, z, 654), years, full, 0f, 0);
                    return true;
                }
                BlockState sap = sp == null ? NONE : sapling(sp.log);
                return sap != NONE && setPlant(sap, pos, x, z);
            }
            return false;
        }

        /** Share a ground plant takes on a column: that of its biome, by the light and by whether it likes tops or hollows. */
        private static float part(Species s, float share, float l, float top) {
            float v = share * s.light(l);
            if (s.under) v *= 1f - l;
            return s.hummock ? v * 2f * top : s.hollow ? v * 2f * (1f - top) : v;
        }

        private boolean fieldLayer(float[] c, int x, int y, int z, float l, boolean snowy, float open, float top, int cell) {
            float total = 0f;
            for (int i = 0; i < nF; i++) {
                Species s = spF.get(i);
                wF[i] = 0f;
                float g = gF[cell * nF + i];
                if (g <= 0f || c[s.index] <= 0f || snowy && !s.snowOk) continue;
                total += wF[i] = g * part(s, c[s.index], l, top);
            }
            if (DBG && total > 0f) wanted(f.biome[f.k(x, z)], spF, wF, total, Math.min(0.96f, total) * open * (snowy ? 0.35f : 1f));
            if (total <= 0f || u(seed, x, z, L_F * 16) >= Math.min(0.96f, total) * open * (snowy ? 0.35f : 1f)) return false;
            Species s = choose(spF, wF, total, u(seed, x, z, L_F * 16 + 1));
            return s != null && plant(s, x, y, z, u(seed, x, z, L_F * 16 + 2));
        }

        /** {@code height} of uneven ground lays out the carpets of tops and hollows; where a mire has its own surface, {@code low} does (else -1). */
        private boolean groundLayer(float[] c, int x, int y, int z, float l, float open, float height, float low, int cell) {
            float total = 0f;
            for (int i = 0; i < nG; i++) {
                Species s = spG.get(i);
                wG[i] = 0f;
                float g = gG[cell * nG + i];
                if (g <= 0f || c[s.index] <= 0f) continue;
                g *= part(s, c[s.index], l, low < 0f ? 0.5f : low);
                total += wG[i] = s.mat ? carpet(s, g, x, z, height, low >= 0f) : g;
            }
            if (DBG && total > 0f) wanted(f.biome[f.k(x, z)], spG, wG, total, Math.min(1f, total) * open);
            if (total <= 0f || u(seed, x, z, L_G * 16) >= Math.min(1f, total) * open) return false;
            Species s = choose(spG, wG, total, u(seed, x, z, L_G * 16 + 1));
            if (s == null || low >= 0f && s.id.equals("sphagnum") && level.getBlockState(mp.set(x, y - 1, z)).is(Blocks.MOSS_BLOCK)) return false;
            float which = u(seed, x, z, L_G * 16 + 2);
            if (s.mat && s.blocks.length > 1) {
                // tufts stand among a carpet and break up its border; a carpet of two flat kinds has them side by side in patches
                which = s.blocks[1].id().startsWith("crown:") ? which < (depth[s.index] < RIM ? 0.92f : 0.78f) ? 0.999f : 0f
                        : Math.min(0.999f, below(EVEN, matValue(ExactPlaces.of(x, noiseOx), ExactPlaces.of(z, noiseOz), 53.1f * s.index + 400f, 0f, 0f)));
            }
            return plant(s, x, y, z, which);
        }

        /**
         * A carpet that covers {@code share} of the ground lies in patches some blocks wide: nearly closed inside, with a
         * frayed border, on the tops or in the hollows of uneven ground ({@code !level}) if the plant asks for them. The mean over
         * the land stays the share.
         */
        private float carpet(Species s, float share, int x, int z, float height, boolean level) {
            float a = Math.min(1f, share / CLOSED);
            if (a <= 0.002f) return 0f;
            float side = level ? 0f : s.hummock ? 1f : s.hollow ? -1f : 0f;
            float r = below(side == 0f ? EVEN : UNEVEN, matValue(ExactPlaces.of(x, noiseOx), ExactPlaces.of(z, noiseOz), 53.1f * (s.index + 1), side, height));
            float w = Math.min(0.1f, Math.min(a, 1f - a));
            depth[s.index] = (r - 1f + a) / a;
            return Math.max(CLOSED, share) * (w < 1e-4f ? 1f : smooth(1f - a - w, 1f - a + w, r));
        }

        /**
         * The wettest spots of a sloping mire: bare peat mud, and in the midst of it open water one block deep where the
         * ground holds it. A pool has an uneven outline: in every row and column each third block stays mud, with what
         * grows on it. 2 where water stands now, 1 on mud, 0 where the ground is as it was.
         */
        private int hollow(int x, int y, int z, BlockState below) {
            float r = below(EVEN, matValue(ExactPlaces.of(x, noiseOx), ExactPlaces.of(z, noiseOz), 911f, 0f, 0f));
            if (r <= 1f - BARE_PEAT - PUDDLE || !below.is(BlockTags.SUBSTRATE_OVERWORLD)) return 0;
            if (r > 1f - PUDDLE && Math.floorMod(x + z, 3) != 0) {
                // ground of the same height or higher all round, or water at the same height, and nothing built beside it
                boolean tight = level.getBlockState(mp.set(x, y - 2, z)).isSolid();
                for (int i = 0; i < 9 && tight; i++) {
                    BlockState b = level.getBlockState(mp.set(x + i % 3 - 1, y - 1, z + i / 3 - 1));
                    tight = b.is(BlockTags.SUBSTRATE_OVERWORLD) || b.is(Blocks.WATER) && b.getFluidState().isSource();
                }
                if (tight) {
                    level.setBlock(new BlockPos(x, y - 1, z), Blocks.WATER.defaultBlockState(), 2);
                    return 2;
                }
            }
            level.setBlock(new BlockPos(x, y - 1, z), Blocks.MUD.defaultBlockState(), 2);
            return 1;
        }

        private static BlockState sapling(String log) {
            if (log == null) return NONE;
            String l = log.replace("stripped_", "");
            String n = l.startsWith("mangrove") ? "mangrove_propagule" : l.startsWith("stripped") ? null
                    : l.endsWith("_log") ? l.substring(0, l.length() - 4) + "_sapling" : null;
            return n == null ? NONE : block(n);
        }

        private static Species choose(List<Species> list, float[] w, float total, float u) {
            float t = u * total;
            for (int i = 0; i < list.size(); i++) {
                t -= w[i];
                if (t < 0f && w[i] > 0f) return list.get(i);
            }
            return null;
        }

        /**
         * Bamboo of the height and with the patch of podzol of the game's own, but so that nothing depends on whether the trees of the
         * next chunk are there already: the patch lies on the ground, also under leaves, and the cane ends under the first of them.
         */
        private boolean bamboo(float podzol, BlockPos pos, RandomSource r) {
            if (!Blocks.BAMBOO.defaultBlockState().canSurvive(level, pos)) return false;
            int high = r.nextInt(12) + 6, n = 0;
            if (r.nextFloat() < podzol) {
                int reach = r.nextInt(4) + 1;
                for (int x = pos.getX() - reach; x <= pos.getX() + reach; x++) for (int z = pos.getZ() - reach; z <= pos.getZ() + reach; z++) {
                    int dx = x - pos.getX(), dz = z - pos.getZ();
                    if (dx * dx + dz * dz > reach * reach || !f.inside(x, z)) continue;
                    int y = groundY(x, z);
                    if (y != NO_GROUND && level.getBlockState(mp.set(x, y - 1, z)).is(BlockTags.BENEATH_BAMBOO_PODZOL_REPLACEABLE)) {
                        level.setBlock(new BlockPos(x, y - 1, z), Blocks.PODZOL.defaultBlockState(), 2);
                    }
                }
            }
            while (n < high && LivingTreePlacer.caneRoom(level.getBlockState(mp.set(pos.getX(), pos.getY() + n, pos.getZ())))) n++;
            if (n > 0) LivingTreePlacer.cane(level, pos, n);
            return true;
        }

        /** The column at hand is bare sand of a biome that says which of its plants live on sand: no other is chosen there. */
        private boolean onSand;

        /** Places one of the species' blocks (or a configured plant) at the column; false if it cannot grow there. */
        private boolean plant(Species s, int x, int y, int z, float u) {
            if (s.blocks.length == 0 || s.blockWeight <= 0) return false;
            int t = (int) (u * s.blockWeight);
            FloraCatalogue.Block chosen = s.blocks[s.blocks.length - 1];
            for (FloraCatalogue.Block b : s.blocks) {
                t -= b.weight();
                if (t < 0) {
                    chosen = b;
                    break;
                }
            }
            if (!s.keep.isEmpty() && u(seed, x, z, L_F * 16 + 14) >= s.keep(groundClass(level.getBlockState(mp.set(x, y - 1, z))))) return false;
            BlockPos pos = new BlockPos(x, y, z);
            if (chosen.id().startsWith("crown:")) {
                CrownKind kind = CrownKind.of(chosen.id().substring(6));
                BlockState below = level.getBlockState(mp.set(x, y - 1, z));
                if (kind == null || !(below.is(BlockTags.SUBSTRATE_OVERWORLD) || ((s.sandOk || onSand) && (below.is(BlockTags.SAND) || below.is(Blocks.GRAVEL))))) {
                    // on rock lichens are crusts
                    return kind == CrownKind.REINDEER_LICHEN && setPlant(Blocks.PALE_MOSS_CARPET.defaultBlockState(), pos, x, z);
                }
                // plants of every age: one in ten is full grown
                float old = u(seed, x, z, L_F * 16 + 5);
                level.setBlock(pos, LivingBlocks.crown(kind, kind == CrownKind.REINDEER_LICHEN ? old < 0.5f ? 2 : 3 : old < 0.2f ? 0 : old < 0.6f ? 1 : old < 0.9f ? 2 : 3, false), 2);
                if (DBG) tab("F|" + f.biome[f.k(x, z)] + "|" + s.id + "|" + chosen.id());
                return true;
            }
            if (chosen.id().startsWith("cf:")) {
                Placer p = res.configured.get(chosen.id());
                if (p == null) return false;
                if (s.needWater && (!nearWater(x, y - 1, z) || lives && !Blocks.SUGAR_CANE.defaultBlockState().canSurvive(level, pos))) return false;
                // bamboo grows as high as a house, reeds and papyrus higher than a man: they keep more distance than grass
                if (town && p.configured != null && CoastVeto.settled(p.configured, pos)) return false;
                RandomSource r = new XoroshiroRandomSource(hash(seed, x, z, L_F * 16 + 5));
                boolean stands = lives && p.configured != null && p.configured.config() instanceof ProbabilityFeatureConfiguration c && p.configured.feature() instanceof BambooFeature
                        ? bamboo(c.probability, pos, r) : p.place(level, gen, r, pos);
                if (DBG && stands) tab("F|" + f.biome[f.k(x, z)] + "|" + s.id + "|" + chosen.id());
                return stands;
            }
            BlockState st = block(chosen.id());
            if (st == NONE) return false;
            boolean sand = level.getBlockState(mp.set(x, y - 1, z)).is(BlockTags.SAND);
            if (sand && !s.sandOk && !onSand) return false;
            if (!setPlant(st, pos, x, z)) {
                // on bare sand another block of the plant that bears it: dry grass for green
                if (!sand) return false;
                boolean stands = false;
                for (FloraCatalogue.Block b : s.blocks) {
                    if (stands || b == chosen || b.id().indexOf(':') >= 0 || block(b.id()) == NONE) continue;
                    stands = setPlant(block(b.id()), pos, x, z);
                }
                if (!stands) return false;
            }
            if (DBG) tab("F|" + f.biome[f.k(x, z)] + "|" + s.id + "|" + chosen.id());
            return true;
        }

        /** A place for a pool of the next chunk, which may be dug already or not: what stands in this chunk counts on neither its water nor its ground. */
        private boolean otherPool(int x, int z) {
            return lives && (x < cx || z < cz || x > cx + 15 || z > cz + 15) && SurfacePoolsFeature.wanted(level, x, z);
        }

        private boolean nearWater(int x, int y, int z) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int nx = x + d.getStepX(), nz = z + d.getStepZ();
                if (!level.getBlockState(mp.set(nx, y, nz)).getFluidState().isEmpty() && !otherPool(nx, nz)) return true;
            }
            return false;
        }

        private boolean setPlant(BlockState st, BlockPos pos, int x, int z) {
            Block b = st.getBlock();
            st = vary(st, x, z);
            if (!st.canSurvive(level, pos)) return false;
            if (b instanceof DoublePlantBlock) {
                if (pos.getY() + 1 >= level.getMaxY()) return false;
                BlockState over = level.getBlockState(pos.above());
                // (close under the leaves of a tree nothing else grows in its stead: they may come with the next chunk only)
                if (!over.isAir()) return lives && (over.is(BlockTags.LEAVES) || over.getBlock() instanceof LivingWoodBlock);
                DoublePlantBlock.placeAt(level, st, pos, 2);
                return true;
            }
            if (st.is(Blocks.PUMPKIN) || st.is(Blocks.MELON)) {
                if (!level.getBlockState(pos.below()).is(BlockTags.SUBSTRATE_OVERWORLD)) return false;
            }
            level.setBlock(pos, st, 2);
            return true;
        }

        /** Random facing, flower count and age where a plant has them. */
        private BlockState vary(BlockState st, int x, int z) {
            long h = hash(seed, x, z, L_G * 16 + 9);
            for (Property<?> p : st.getProperties()) {
                String n = p.getName();
                if (n.equals("facing") || n.equals("flower_amount") || n.equals("segment_amount") || n.equals("age")) {
                    st = setAny(st, p, h);
                    h = mix(h);
                }
            }
            return st;
        }

        private static <T extends Comparable<T>> BlockState setAny(BlockState st, Property<T> p, long h) {
            List<T> values = new ArrayList<>(p.getPossibleValues());
            if (p.getName().equals("facing")) values.removeIf(v -> v instanceof Direction d && !d.getAxis().isHorizontal());
            if (values.isEmpty()) return st;
            return st.setValue(p, values.get((int) Math.floorMod(h, (long) values.size())));
        }

        /**
         * Fresh-water plants: pondweed (seagrass, tall where it is deep) on the slow margins of rivers and in lakes and
         * pools, lily pads on warm still shallows; the fast centre of a river stays bare. More of both where it is warm
         * and wet; none in salt water (the sea keeps its own) or under ice-cold climates.
         */
        private boolean water(int x, int y, int z, int k) {
            if (f.sal[k] > 0.3f) return false;
            int depth = waterDepth(x, y, z);
            if (depth == 0 || depth > 5) return false;
            boolean river = f.waterTop[k] != Integer.MIN_VALUE && f.current[k] != 0;
            float speed = river ? f.current[k] / 255f : 0f;
            if (speed >= 0.45f || (river && depth >= 4 && speed > 0.25f)) return false;
            float warm = smooth(4f, 14f, f.t[k]);
            float wet = smooth(250f, 900f, f.p[k]);
            float calm = 1f - smooth(0.05f, 0.45f, speed);
            float patch = smooth(-0.3f, 0.5f, nz(DRIFT, x, z, 911f));
            BlockState top = level.getBlockState(mp.set(x, y + depth, z));
            if (depth <= 2 && top.isAir() && speed < 0.2f
                    && u(seed, x, z, L_A * 16) < 0.07f * warm * wet * patch) {
                level.setBlock(new BlockPos(x, y + depth, z), Blocks.LILY_PAD.defaultBlockState(), 2);
                return true;
            }
            float pGrass = 0.3f * smooth(0f, 8f, f.t[k]) * (0.3f + 0.7f * wet) * calm * (0.35f + 0.65f * patch);
            if (u(seed, x, z, L_A * 16 + 1) >= pGrass || !level.getBlockState(mp.set(x, y, z)).is(Blocks.WATER)) return false;
            BlockPos p = new BlockPos(x, y, z);
            if (depth >= 2 && u(seed, x, z, L_A * 16 + 2) < 0.35f && level.getBlockState(p.above()).is(Blocks.WATER)) {
                BlockState lower = Blocks.TALL_SEAGRASS.defaultBlockState()
                        .setValue(net.minecraft.world.level.block.TallSeagrassBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER);
                if (lower.canSurvive(level, p)) {
                    level.setBlock(p, lower, 2);
                    level.setBlock(p.above(), Blocks.TALL_SEAGRASS.defaultBlockState()
                            .setValue(net.minecraft.world.level.block.TallSeagrassBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 2);
                    return true;
                }
            }
            BlockState sg = Blocks.SEAGRASS.defaultBlockState();
            if (sg.canSurvive(level, p)) {
                level.setBlock(p, sg, 2);
                return true;
            }
            return false;
        }
    }
}
