package com.github.xandergos.terraindiffusionmc.worldgen;

import com.github.xandergos.terraindiffusionmc.pipeline.FastNoiseLite;
import com.github.xandergos.terraindiffusionmc.pipeline.Talus;
import com.github.xandergos.terraindiffusionmc.trees.Hangings;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.world.RiverWater;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import com.github.xandergos.terraindiffusionmc.world.WorldDecor;
import com.github.xandergos.terraindiffusionmc.world.WorldSlopes;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.DecorBlocks.Rock;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.GroundDecorBlock;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.GroundDecorBlock.Kind;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.level.levelgen.structure.Structure;

import java.util.ArrayList;
import java.util.List;

/**
 * Loose objects on the ground of one biome: pebbles, rocks and boulders of the local rock, sticks of
 * the trees around, pinecones under conifers, shells and driftwood on beaches, bones in deserts; on
 * river beds and bars pebbles and rocks sorted by the current (read from the bed {@link RiverbedFeature}
 * dressed: gravel and cobbles carry rocks, sand pebbles, mud sticks), on river and lake banks
 * driftwood. Under water everything is waterlogged.
 *
 * <p>Placed once per chunk in the top-layer step, after the plants and trees (so it never takes the place
 * of a plant and lands on the finished ground, under tree crowns too) but before snow and ice
 * ({@code freeze_top_layer}, which then lies around the decorations), for the columns of its own biome
 * only. Sticks on banks and bars follow the biome's trees (driftwood where it has none). Whether a column
 * carries something, and what, depends only on the world seed and the position, so the result is the
 * same whatever order chunks are generated in. Only the chunk's own blocks are read and written, and
 * its biome comes from the biome source ({@link ColumnFeatureUtil#biomeAt}), never from a neighbouring
 * chunk. Chunks referenced by a surface structure (villages, temples...) are left alone.
 *
 * <p>Gated on {@link WorldDecor#groundDecorations()}: worlds made before decor version 1 never get any.
 */
public class GroundDecorFeature extends Feature<GroundDecorFeature.Config> {
    /** Natural ground a decoration may lie on (generated tag). */
    public static final TagKey<Block> GROUND = TagKey.create(Registries.BLOCK,
            Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "decor_ground"));
    /** Deepest lake or sea water (blocks) whose floor still gets decorations. */
    private static final int MAX_DEPTH = 8;
    private static final int SALT = 0x6D3C1;

    /** Expected objects per chunk (256 columns) of each kind, and the materials to make them of. */
    public record Config(ResourceKey<Biome> biome, float pebbles, float rocks, float boulders, float sticks,
                         float pinecones, float shells, float bones, float driftwood, float moss,
                         List<String> rockMaterials, boolean geology, List<String> woods, float water, float river)
            implements FeatureConfiguration {
        public static final Codec<Config> CODEC = RecordCodecBuilder.create(i -> i.group(
                ResourceKey.codec(Registries.BIOME).fieldOf("biome").forGetter(Config::biome),
                Codec.FLOAT.optionalFieldOf("pebbles", 0f).forGetter(Config::pebbles),
                Codec.FLOAT.optionalFieldOf("rocks", 0f).forGetter(Config::rocks),
                Codec.FLOAT.optionalFieldOf("boulders", 0f).forGetter(Config::boulders),
                Codec.FLOAT.optionalFieldOf("sticks", 0f).forGetter(Config::sticks),
                Codec.FLOAT.optionalFieldOf("pinecones", 0f).forGetter(Config::pinecones),
                Codec.FLOAT.optionalFieldOf("shells", 0f).forGetter(Config::shells),
                Codec.FLOAT.optionalFieldOf("bones", 0f).forGetter(Config::bones),
                Codec.FLOAT.optionalFieldOf("driftwood", 0f).forGetter(Config::driftwood),
                Codec.FLOAT.optionalFieldOf("moss", 0f).forGetter(Config::moss),
                Codec.STRING.listOf().optionalFieldOf("rock_materials", List.of("stone")).forGetter(Config::rockMaterials),
                Codec.BOOL.optionalFieldOf("geology", false).forGetter(Config::geology),
                Codec.STRING.listOf().optionalFieldOf("woods", List.of()).forGetter(Config::woods),
                Codec.FLOAT.optionalFieldOf("water", 0.8f).forGetter(Config::water),
                Codec.FLOAT.optionalFieldOf("river", 1f).forGetter(Config::river)
        ).apply(i, Config::new));
    }

    /**
     * Stones from rockfall per 256 columns (pebbles, rocks, boulders) by talus zone ({@link Talus}): few and small
     * on the fine scree under the cliff, more and bigger down the talus, most boulders at its foot and out where the
     * biggest blocks run out (fall sorting).
     */
    private static final float[][] TALUS_RATES = {
            {0f, 0f, 0f},        // none
            {6f, 1.5f, 0.2f},    // fine scree
            {5f, 4f, 1f},        // cobble scree
            {3f, 8f, 5f},        // coarse blocks at the foot
            {1f, 3f, 4f},        // boulder runout
            {0f, 0f, 0f}};       // cliff
    private static final float TALUS_MAX = 16f;
    /**
     * Share of a biome's own boulders kept away from rockfall (glacial erratics, weathered corestones) when the
     * talus model places the boulders that fell from cliffs.
     */
    private static final float BOULDERS_ELSEWHERE = 0.25f;

    /** What a column is, for the choice of kind. */
    private enum Site { LAND, SHORE, BAR, RIVER_BED, WATER_BED }

    public GroundDecorFeature() {
        super(Config.CODEC);
    }

    /** The patch noise of one world seed (seed and noise swapped together, so never mismatched). */
    private record Patches(long seed, FastNoiseLite noise) {
    }

    private static volatile Patches patches;

    private static FastNoiseLite patches(long seed) {
        Patches p = patches;
        if (p == null || p.seed != seed) {
            p = new Patches(seed, ColumnFeatureUtil.simplex(seed, SALT, 2));
            patches = p;
        }
        return p.noise;
    }

    @Override
    public boolean place(FeaturePlaceContext<Config> ctx) {
        if (!WorldDecor.groundDecorations()) return false;
        Config cfg = ctx.config();
        WorldGenLevel level = ctx.level();
        int cx = ctx.origin().getX() & ~15, cz = ctx.origin().getZ() & ~15;
        ChunkAccess chunk = level.getChunk(cx >> 4, cz >> 4);
        if (chunk.hasAnyStructureReferences()) {
            for (Structure s : chunk.getAllReferences().keySet()) {
                if (s.step() == GenerationStep.Decoration.SURFACE_STRUCTURES && !chunk.getReferencesForStructure(s).isEmpty()) {
                    return false;
                }
            }
        }
        long seed = level.getSeed();
        FastNoiseLite noise = patches(seed);
        boolean ours = SeaLevelShift.isOurs(ctx.chunkGenerator());
        boolean live = !(level instanceof WorldGenRegion);   // placed by command: the stored biomes count
        // where trees have wood of their own, those of the next chunk may stand here already or not: they are looked past either way
        boolean lives = com.github.xandergos.terraindiffusionmc.world.WorldFlora.livingTrees();

        float land = cfg.pebbles + cfg.rocks + cfg.boulders + cfg.sticks + cfg.pinecones + cfg.shells + cfg.bones
                + cfg.driftwood;
        // sticks washed up on banks and bars follow the trees of the biome: none where there are none
        // (driftwood instead, a little of it), all of them in woodland
        float trees = cfg.woods.isEmpty() ? 0f : Math.min(1f, cfg.sticks / 2f);
        float washed = 0.2f * (1f - trees);
        // the most any site can ask for, per column (rivers: up to ~60 objects per 256 wet columns)
        float shore = 10f * cfg.river + 2f * cfg.driftwood + 1.5f * cfg.shells + cfg.pebbles + 2f;
        float upper = Math.max(Math.max(land * 2.2f, 58f * cfg.river), Math.max(shore, cfg.water * 2.2f * land)) / 256f;
        // rockfall: stones and boulders where the talus model lands them (see Talus), in place of most of the
        // biome's own boulders
        boolean talus = ours && WorldSlopes.talus();
        if (talus) upper = Math.max(upper, (land * 2.2f + TALUS_MAX) / 256f);
        float dry = Math.max(shore, land * 2.2f + (talus ? TALUS_MAX : 0f)) / 256f;   // the most on dry land, at the water or away from it
        if (upper <= 0f) return false;

        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        List<Rock> local = null;
        int placed = 0;
        for (int dz = 0; dz < 16; dz++) {
            for (int dx = 0; dx < 16; dx++) {
                int x = cx + dx, z = cz + dz;
                long h = Geology.hash(seed, x, 0, z, SALT);
                float r = Geology.u01(h);
                if (r >= upper) continue;

                // the spot: the first open block at or a little above the ground as generated; under a
                // crown, down through its leaves and boughs (and the air or water beneath them) to the ground
                int y0 = level.getHeight(live ? Heightmap.Types.OCEAN_FLOOR : Heightmap.Types.OCEAN_FLOOR_WG, x, z);
                int floor = Math.max(level.getMinY() + 1, y0 - 48);
                while (y0 > floor) {
                    BlockState below = level.getBlockState(pos.set(x, y0 - 1, z));
                    if (!below.is(BlockTags.LEAVES) && !below.isAir() && !(below.getBlock() instanceof LivingWoodBlock) && !(lives && Hangings.loose(below)) && !(below.is(Blocks.WATER) && below.getFluidState().isSource())) {
                        break;
                    }
                    y0--;
                }
                int y = Integer.MIN_VALUE;
                boolean wet = false;
                for (int dy = 0; dy <= 3; dy++) {
                    BlockState s = level.getBlockState(pos.set(x, y0 + dy, z));
                    if (s.isAir()) {
                        y = y0 + dy;
                        break;
                    }
                    if (s.is(Blocks.WATER) && s.getFluidState().isSource()) {
                        y = y0 + dy;
                        wet = true;
                        break;
                    }
                    if (!s.isFaceSturdy(level, pos, net.minecraft.core.Direction.UP)) break;   // a plant, snow...
                }
                if (y == Integer.MIN_VALUE) continue;
                BlockState ground = level.getBlockState(pos.set(x, y - 1, z));
                if (!ground.is(GROUND) || !GroundDecorBlock.canStandOn(level, pos)) continue;
                pos.set(x, y, z);
                Holder<Biome> biome = live ? level.getBiome(pos) : ColumnFeatureUtil.biomeAt(level, pos);
                if (!biome.is(cfg.biome)) continue;

                boolean channel = ours && RiverWater.inChannel(x, z);
                Site site;
                if (wet) {
                    int depth = 0;
                    while (depth <= MAX_DEPTH && level.getBlockState(pos.set(x, y + depth + 1, z)).is(Blocks.WATER)) depth++;
                    if (!channel && depth > MAX_DEPTH) continue;
                    // at the very top of the water where it will freeze over: not there (a waterlogged
                    // block does not freeze, it would leave a hole in the ice)
                    if (depth == 0 && biome.value().shouldFreeze(level, pos.set(x, y, z), false)) continue;
                    site = channel ? Site.RIVER_BED : Site.WATER_BED;
                } else if (channel) {
                    site = Site.BAR;
                } else {
                    if (r >= dry) continue;
                    site = nearWater(level, pos, x, y, z, cx, cz, lives) ? Site.SHORE : Site.LAND;
                }

                float patch = 1f + 1.2f * noise.at(x / 22.0, z / 22.0);
                patch = Math.max(0.15f, Math.min(2.2f, patch));
                Kind kind = null;
                boolean fallen = false;   // fell from a cliff: made of the cliff's rock
                String wood = null;
                boolean shell = false, drift = false, bone = false, cone = false;
                float acc = 0f;
                // cumulative choice; r is in [0, upper)
                switch (site) {
                    case RIVER_BED, BAR -> {
                        float m = cfg.river / 256f;
                        boolean coarse = isCoarse(ground), sandy = ground.is(BlockTags.SAND), muddy = isMuddy(ground);
                        float peb = coarse ? 34 : sandy ? 14 : muddy ? 4 : 10;
                        float rock = coarse ? 12 : sandy ? 3 : muddy ? 0.5f : 4;
                        float boul = coarse ? 1.5f : 0.2f;
                        float stick = (site == Site.BAR ? 6 : muddy ? 5 : 1.5f) * trees;
                        float dw = site == Site.BAR ? 3 + 6 * washed : 0;
                        if (r < (acc += peb * m)) kind = Kind.PEBBLES;
                        else if (r < (acc += rock * m)) kind = Kind.ROCK;
                        else if (r < (acc += boul * m)) kind = Kind.BOULDER;
                        else if (r < (acc += stick * m)) kind = Kind.STICKS;
                        else if (r < (acc += dw * m)) drift = true;
                    }
                    case SHORE -> {
                        float m = 1f / 256f;
                        if (r < (acc += 8f * cfg.river * trees * m)) kind = Kind.STICKS;
                        else if (r < (acc += ((2f + 8f * washed) * cfg.river + cfg.driftwood * 2f) * m)) drift = true;
                        else if (r < (acc += cfg.shells * 1.5f * m)) shell = true;
                        else if (r < (acc += (cfg.pebbles + 2f) * m)) kind = Kind.PEBBLES;
                    }
                    case WATER_BED -> {
                        float m = cfg.water * patch / 256f;
                        if (r < (acc += cfg.pebbles * m)) kind = Kind.PEBBLES;
                        else if (r < (acc += cfg.rocks * m)) kind = Kind.ROCK;
                        else if (r < (acc += cfg.boulders * m)) kind = Kind.BOULDER;
                        else if (r < (acc += cfg.shells * m)) shell = true;
                        else if (r < (acc += 0.5f * cfg.sticks * m)) kind = Kind.STICKS;   // sunken
                    }
                    case LAND -> {
                        float m = patch / 256f, s = 1f / 256f;
                        float[] fall = TALUS_RATES[talus ? Talus.zone(TalusSurfaceRule.classAt(x, z)) : Talus.NONE];
                        if (r < (acc += fall[0] * s)) { kind = Kind.PEBBLES; fallen = true; }
                        else if (r < (acc += fall[1] * s)) { kind = Kind.ROCK; fallen = true; }
                        else if (r < (acc += fall[2] * s)) { kind = Kind.BOULDER; fallen = true; }
                        else if (r < (acc += cfg.pebbles * m)) kind = Kind.PEBBLES;
                        else if (r < (acc += cfg.rocks * m)) kind = Kind.ROCK;
                        else if (r < (acc += cfg.boulders * (talus ? BOULDERS_ELSEWHERE : 1f) * m)) kind = Kind.BOULDER;
                        else if (r < (acc += cfg.sticks * s)) kind = Kind.STICKS;
                        else if (r < (acc += cfg.pinecones * s)) cone = true;
                        else if (r < (acc += cfg.shells * s)) shell = true;
                        else if (r < (acc += cfg.bones * s)) bone = true;
                        else if (r < (acc += cfg.driftwood * s)) drift = true;
                    }
                }
                Block block;
                if (shell) block = DecorBlocks.SEASHELL;
                else if (drift) block = DecorBlocks.DRIFTWOOD;
                else if (bone) block = DecorBlocks.BONES;
                else if (cone) block = DecorBlocks.PINECONE;
                else if (kind == Kind.STICKS) {
                    List<String> w = cfg.woods;
                    wood = w.isEmpty() ? "oak" : w.get((int) ((h >>> 20) % w.size()));
                    block = DecorBlocks.sticks(wood);
                } else if (kind != null) {
                    Rock rock = fallen ? Rock.of(TalusSurfaceRule.parentRock(x, y - 1, z)) : Rock.of(ground);
                    if (rock == null || wet || site == Site.BAR) {
                        if (local == null) local = localRocks(cfg, cx, cz, y);
                        rock = local.get((int) ((h >>> 24) % local.size()));
                    }
                    if (kind != Kind.PEBBLES && !wet && cfg.moss > 0f && Geology.u01(h * 31 + 7) < mossChance(cfg.moss, x, z)) {
                        rock = Rock.MOSSY;
                    }
                    block = DecorBlocks.rock(rock, kind);
                } else {
                    continue;
                }
                if (kind == Kind.BOULDER && !wet) {
                    BlockState above = level.getBlockState(pos.set(x, y + 1, z));
                    if (!above.isAir() && !(lives && (above.is(BlockTags.LEAVES) || above.getBlock() instanceof LivingWoodBlock || Hangings.loose(above)))) continue;
                }
                if (com.github.xandergos.terraindiffusionmc.village.SettlementVeto.vetoed(x, z, false) || com.github.xandergos.terraindiffusionmc.village.SettlementVeto.laid(x, y - 1, z)) continue;
                level.setBlock(pos.set(x, y, z), block.defaultBlockState().setValue(GroundDecorBlock.WATERLOGGED, wet), 2);
                placed++;
            }
        }
        return placed > 0;
    }

    /**
     * The biome's moss rate where the ground is damp and shaded: scaled by the topographic wetness index (Beven and
     * Kirkby 1979) and by the heat load (McCune and Keon 2002) of the slope, so rocks in seeps, hollows and on
     * pole-facing slopes are mossy and those on dry sun-facing slopes and noses bare. About the biome's rate on
     * level ground of middling wetness. Reads the terrain tiles only.
     */
    static float mossChance(float rate, int x, int z) {
        float twi = com.github.xandergos.terraindiffusionmc.worldgen.soil.TopoIndex.twi(x, z);
        float heat = com.github.xandergos.terraindiffusionmc.worldgen.soil.TopoIndex.heatLoadLog(x, z);
        float damp = 0.25f + 1.75f * smoothstep(5f, 10f, twi);
        float shade = (float) Math.exp(-3.0 * heat);
        return Math.min(0.95f, rate * Math.min(3f, damp * shade));
    }

    private static float smoothstep(float a, float b, float v) {
        float t = Math.max(0f, Math.min(1f, (v - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    /** Land within two blocks (inside the chunk) of water at the spot's level; {@code lives}: water that a root or leaves have taken the place of counts too. */
    private static boolean nearWater(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z, int cx, int cz, boolean lives) {
        for (int d = 1; d <= 2; d++) {
            int[][] off = {{d, 0}, {-d, 0}, {0, d}, {0, -d}};
            for (int[] o : off) {
                int nx = x + o[0], nz = z + o[1];
                if (nx < cx || nz < cz || nx >= cx + 16 || nz >= cz + 16) continue;
                if (lives && SurfacePoolsFeature.wanted(level, nx, nz)) {
                    // a pool, with a root in its place or not: the map tells
                    int top = ColumnFeatureUtil.mapGround(nx, nz, y), over = ColumnFeatureUtil.mapSurface(nx, nz, top);
                    if (over > top ? y >= top && y <= over : (top == y || top == y + 1) && SurfacePoolsFeature.flat(nx, nz, top - 1)) return true;
                } else if (water(level, pos.set(nx, y - 1, nz), lives) || water(level, pos.set(nx, y, nz), lives)) return true;
            }
        }
        return false;
    }

    private static boolean water(WorldGenLevel level, BlockPos p, boolean lives) {
        BlockState s = level.getBlockState(p);
        if (s.is(Blocks.WATER)) return true;
        if (!lives || !(s.is(BlockTags.LEAVES) || s.getBlock() instanceof LivingWoodBlock)) return false;
        // (a root as wide as a block holds no water: it stands where some would be)
        int ground = ColumnFeatureUtil.mapGround(p.getX(), p.getZ(), p.getY() + 1);
        return !s.getFluidState().isEmpty() || p.getY() >= ground && p.getY() < ColumnFeatureUtil.mapSurface(p.getX(), p.getZ(), ground);
    }

    private static boolean isCoarse(BlockState s) {
        return s.is(Blocks.GRAVEL) || s.is(Blocks.COBBLESTONE) || s.is(Blocks.MOSSY_COBBLESTONE)
                || s.is(BlockTags.BASE_STONE_OVERWORLD) || Rock.of(s) != null;
    }

    private static boolean isMuddy(BlockState s) {
        return s.is(Blocks.MUD) || s.is(Blocks.CLAY) || s.is(Blocks.MUDDY_MANGROVE_ROOTS) || s.is(Blocks.DIRT)
                || s.is(Blocks.COARSE_DIRT) || s.is(Blocks.PACKED_MUD);
    }

    /**
     * The rocks loose stones of this chunk are made of: in biomes whose cliffs show the strata, the rock
     * under the chunk's middle (Geology); otherwise, or if that gives nothing usable, the biome's own palette.
     */
    private static List<Rock> localRocks(Config cfg, int cx, int cz, int y) {
        List<Rock> out = new ArrayList<>();
        if (cfg.geology) {
            try {
                Geology.Column col = new Geology.Column(cx + 8, cz + 8);
                for (int d = 2; d <= 26; d += 4) {
                    Rock r = Rock.of(col.blockAt(y - d));
                    if (r != null) out.add(r);
                }
            } catch (RuntimeException ignored) {
                // no terrain (a test world): the palette below
            }
        }
        if (out.isEmpty()) {
            for (String m : cfg.rockMaterials) {
                Rock r = Rock.byId(m);
                if (r != null) out.add(r);
            }
        }
        if (out.isEmpty()) out.add(Rock.STONE);
        return out;
    }
}
