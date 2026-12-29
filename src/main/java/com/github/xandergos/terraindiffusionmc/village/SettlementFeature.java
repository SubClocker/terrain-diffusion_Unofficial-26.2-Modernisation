package com.github.xandergos.terraindiffusionmc.village;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.village.building.Signs;
import com.github.xandergos.terraindiffusionmc.world.SeaLevelShift;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws the settlements and roads of Terrain Diffusion worlds (in place of vanilla villages): once per chunk, at the surface
 * structures step, every settlement whose footprint touches the chunk and every road draws its part of it
 * ({@link SettlementPlacer}). The settlement list ({@link SettlementIndex}) costs nothing to query; a settlement's plan
 * is made when new ground comes near it ({@link SettlementAhead}), at the latest for the first of its chunks, and kept
 * for the others.
 */
public class SettlementFeature extends Feature<NoneFeatureConfiguration> {
    private static final Logger LOG = LoggerFactory.getLogger(SettlementFeature.class);

    public SettlementFeature() {
        super(NoneFeatureConfiguration.CODEC);
        KeptTree.inGame();
    }

    /** At the beginning of a chunk's decoration: whatever asks {@link SettlementVeto} in it must get the same answer in every order of chunks. */
    public static void before(int minX, int minZ) {
        try {
            SettlementVeto.ready(minX, minZ);
        } catch (RuntimeException e) {
            if (!LocalTerrainProvider.letGo()) LOG.warn("Settlement planning failed at chunk {}, {}", minX >> 4, minZ >> 4, e);
        }
    }

    /** At the end of a chunk's decoration: what trees that grow there later must know is written down with the chunk. */
    public static void after(ChunkAccess chunk) {
        if (!SettlementIndex.enabled()) return;
        try {
            ClearAir.note(chunk);
        } catch (RuntimeException e) {
            LOG.warn("The ways in chunk {}, {} could not be written down", chunk.getPos().x(), chunk.getPos().z(), e);
        }
    }

    @Override
    public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> ctx) {
        if (!SeaLevelShift.isOurs(ctx.chunkGenerator()) || !SettlementIndex.enabled()) return false;
        BlockPos o = ctx.origin();
        int chunkX = o.getX() >> 4, chunkZ = o.getZ() >> 4;
        try {
            // all plans that reach here are made now: whatever is placed in this chunk later asks them, and must get the same answer in every order of chunks
            SettlementVeto.ready(o.getX() & ~15, o.getZ() & ~15);
            LevelSink sink = new LevelSink(ctx.level(), chunkX, chunkZ);
            boolean any = SettlementPlacer.placeChunk(sink, chunkX, chunkZ) > 0;
            for (KeptTree t : sink.kept) KeptTrees.place(ctx.level(), t, chunkX << 4, chunkZ << 4);
            return any;
        } catch (RuntimeException e) {
            LOG.warn("Settlement drawing failed in chunk {}, {}", chunkX, chunkZ, e);
            return false;
        }
    }

    /** The chunk being generated, as a {@link BlockSink}. */
    static final class LevelSink implements BlockSink {
        private final WorldGenLevel level;
        private final int chunkX, chunkZ;
        private final Laid laid;
        private final int[] surface = new int[256], water = new int[256];
        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        /** The living trees whose feet are in the chunk; they grow when everything else stands. */
        final java.util.List<KeptTree> kept = new java.util.ArrayList<>();

        LevelSink(WorldGenLevel level, int chunkX, int chunkZ) {
            this.level = level;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            laid = Laid.begin(chunkX, chunkZ);
            java.util.Arrays.fill(surface, Integer.MAX_VALUE);
        }

        @Override
        public boolean writable(int x, int z) {
            return x >> 4 == chunkX && z >> 4 == chunkZ;
        }

        @Override
        public BlockState get(int x, int y, int z) {
            if (y < level.getMinY() || y > level.getMaxY()) return Blocks.AIR.defaultBlockState();
            BlockState b = level.getBlockState(pos.set(x, y, z));
            return !root(b, x, y, z) ? b : (y == Terrain.over(x, z) - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState();
        }

        /** Living wood in the place of soil: a root, or the foot of a trunk on a slope. The town takes it for the soil it was. */
        private static boolean root(BlockState b, int x, int y, int z) {
            return b.getBlock() instanceof LivingWoodBlock && y < Terrain.over(x, z);
        }

        @Override
        public void set(int x, int y, int z, BlockState state) {
            if (!writable(x, z) || y < level.getMinY() || y > level.getMaxY()) return;
            // Chunks are made in any order, and a tree of the chunk next door may be there already. Then it is as if it came after: a root
            // goes through plain soil, not through ploughland or paving, and a bough hangs where the house left air.
            if (KeptTree.living() && (state.isAir() || state.is(BlockTags.SUBSTRATE_OVERWORLD))) {
                BlockState b = level.getBlockState(pos.set(x, y, z));
                if (state.isAir() ? grown(b) : root(b, x, y, z)) return;
            }
            level.setBlock(pos.set(x, y, z), state, 2);
            laid.set(x, y, z, state);
            // fences, walls, panes and stairs join their neighbours when the chunk is first loaded
            Block b = state.getBlock();
            if (b instanceof CrossCollisionBlock || b instanceof WallBlock || b instanceof StairBlock || b instanceof FenceGateBlock) level.getChunk(pos).markPosForPostProcessing(pos);
        }

        /** Wood and leaves of a living tree. Crowns end before anything built ({@link SettlementVeto}, {@link KeptTree}), so it may hang there. */
        private static boolean grown(BlockState s) {
            return s.getBlock() instanceof LivingWoodBlock || s.getBlock() instanceof LeavesBlock && !s.getValue(LeavesBlock.PERSISTENT);
        }

        @Override
        public boolean plant(KeptTree t) {
            if (!KeptTree.living()) return false;
            if (writable(t.p.x(), t.p.z())) kept.add(t);
            return true;
        }

        @Override
        public void sign(int x, int y, int z, BlockState state, String[] lines) {
            if (!writable(x, z)) return;
            set(x, y, z, state);
            if (!(level.getBlockEntity(pos.set(x, y, z)) instanceof SignBlockEntity e)) return;
            SignText t = new SignText();
            for (int i = 0; i < Math.min(4, lines.length); i++) t = t.setMessage(i, lines[i].startsWith(Signs.KEY) ? Component.translatable(lines[i]) : Component.literal(lines[i]));
            String wood = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            if (wood.startsWith("spruce") || wood.startsWith("dark_oak") || wood.startsWith("mangrove")) t = t.setColor(DyeColor.WHITE);
            // written in as saved data: setText and setWaxed would send an update through a level, and while the chunk is being made there is none
            TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            out.store("front_text", SignText.DIRECT_CODEC, t);
            if (state.getBlock() instanceof WallHangingSignBlock) out.store("back_text", SignText.DIRECT_CODEC, t);   // it is read from both ends of the street
            out.putBoolean("is_waxed", true);
            e.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), out.buildResult()));
        }

        private void scan(int x, int z) {
            int i = ((z & 15) << 4) | (x & 15);
            if (surface[i] != Integer.MAX_VALUE) return;
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
            int w = Integer.MIN_VALUE;
            int y = top - 1, made = Integer.MAX_VALUE;
            for (; y > level.getMinY(); y--) {
                BlockState b = level.getBlockState(pos.set(x, y, z));
                if (b.isAir()) continue;
                if (b.is(Blocks.WATER) || !b.getFluidState().isEmpty() && b.canBeReplaced()) {
                    if (w == Integer.MIN_VALUE) w = y + 1;
                    continue;
                }
                if (b.is(BlockTags.LEAVES) || b.is(BlockTags.LOGS) || b.canBeReplaced() || b.is(BlockTags.FLOWERS)
                        || b.is(Blocks.SNOW) || b.is(Blocks.BAMBOO) || b.is(Blocks.SUGAR_CANE) || b.is(Blocks.CACTUS)) {
                    if (w != Integer.MIN_VALUE) break;
                    // wood below the height the ground was made with is a root or a sunken trunk in the place of soil: it counts as ground
                    if (b.is(BlockTags.LOGS)) {
                        if (made == Integer.MAX_VALUE) made = Terrain.over(x, z);
                        if (y < made) break;
                    }
                    continue;
                }
                break;
            }
            surface[i] = y + 1;
            water[i] = w;
        }

        @Override
        public int surface(int x, int z) {
            scan(x, z);
            return surface[((z & 15) << 4) | (x & 15)];
        }

        @Override
        public int waterSurface(int x, int z) {
            scan(x, z);
            return water[((z & 15) << 4) | (x & 15)];
        }

        @Override
        public int minY() {
            return level.getMinY();
        }

        @Override
        public int maxY() {
            return level.getMaxY();
        }

        @Override
        public void spawnVillager(double x, double y, double z, String profession) {
            Villager v = net.minecraft.world.entity.EntityTypes.VILLAGER.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
            if (v == null) return;
            BlockPos at = BlockPos.containing(x, y, z);
            v.snapTo(x, y, z, (float) (Math.floorMod((long) (x * 31 + z * 17), 360L)), 0f);
            v.finalizeSpawn(level, level.getCurrentDifficultyAt(at), EntitySpawnReason.STRUCTURE, null);
            if (profession != null) {
                BuiltInRegistries.VILLAGER_PROFESSION.get(Identifier.fromNamespaceAndPath("minecraft", profession))
                        .ifPresent(h -> v.setVillagerData(v.getVillagerData().withProfession(h)));
            }
            v.setPersistenceRequired();
            level.addFreshEntityWithPassengers(v);
        }

        @Override
        public void spawnAnimal(double x, double y, double z, String type) {
            boolean leads = type.equals("pillager_captain");
            var et = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.fromNamespaceAndPath("minecraft", leads ? "pillager" : type));
            if (et == null) return;
            var e = et.create(level.getLevel(), EntitySpawnReason.STRUCTURE);
            if (!(e instanceof net.minecraft.world.entity.Mob m)) return;
            BlockPos at = BlockPos.containing(x, y, z);
            m.snapTo(x, y, z, (float) (Math.floorMod((long) (x * 37 + z * 11), 360L)), 0f);
            if (leads && m instanceof net.minecraft.world.entity.monster.PatrollingMonster p) p.setPatrolLeader(true);   // finalizeSpawn gives a leader his banner
            m.finalizeSpawn(level, level.getCurrentDifficultyAt(at), EntitySpawnReason.STRUCTURE, null);
            m.setPersistenceRequired();
            level.addFreshEntityWithPassengers(m);
        }
    }
}
