package com.github.xandergos.terraindiffusionmc.weather.snow;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.worldgen.decor.GroundDecorBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SnowyBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Where snow may lie and how deep, block by block: vanilla's own rule for a snow layer first, then what keeps it off
 * everything people made. Snow only ever takes the place of air and of small wild plants and litter (tag
 * {@code snow_covers}), which come back when it melts.
 */
public final class SnowRules {
    private SnowRules() {
    }

    private static final TagKey<Block> COVERS = tag("snow_covers"), GROUND = tag("snow_ground");

    private static TagKey<Block> tag(String name) {
        return TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, name));
    }

    /** Snow this deep (layers) hides litter and pebbles, grass and flowers, and grass two blocks tall. */
    private static final int HIDES_LOW = 1, HIDES_PLANT = 3, HIDES_TALL = 5;
    private static final ConcurrentHashMap<BlockState, Integer> HIDES = new ConcurrentHashMap<>();

    /** Layers of snow at which a block standing on the ground vanishes under it; 0: never. */
    static int hides(BlockState s) {
        if (s.isAir() || s.is(Blocks.SNOW)) return 0;
        boolean decor = s.getBlock() instanceof GroundDecorBlock d && d.kind != GroundDecorBlock.Kind.BOULDER;
        if (!decor && !(s.getBlock() instanceof CrownBlock) && !s.is(COVERS)) return 0;   // tags may be reloaded: not kept
        return HIDES.computeIfAbsent(s, SnowRules::height);
    }

    private static int height(BlockState s) {
        if (!s.getFluidState().isEmpty() || s.hasBlockEntity()) return 0;
        if (s.getBlock() instanceof CrownBlock) {   // heather, dwarf birch, cotton grass: as high as they are drawn
            CrownKind k = CrownBlock.kind(s);
            float high = k.length * CrownKind.SIZES[CrownBlock.size(s)];
            return k.shrub() && high <= 1f ? Math.max(1, (int) Math.ceil(8 * high - 0.5f)) : 0;
        }
        if (tall(s)) return s.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER ? HIDES_TALL : 0;
        double top = s.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, CollisionContext.empty()).max(Direction.Axis.Y);
        return top <= 0.35 ? HIDES_LOW : HIDES_PLANT;
    }

    static boolean tall(BlockState s) {
        return s.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF);
    }

    /** Vanilla's rule for a snow layer on this block. */
    static boolean bears(BlockState below, ChunkAccess chunk, BlockPos.MutableBlockPos p) {
        if (below.is(BlockTags.CANNOT_SUPPORT_SNOW_LAYER)) return false;
        if (below.is(BlockTags.SUPPORT_OVERRIDE_SNOW_LAYER)) return true;
        return Block.isFaceFull(below.getCollisionShape(chunk, p), Direction.UP)
                || below.is(Blocks.SNOW) && below.getValue(SnowLayerBlock.LAYERS) == 8;
    }

    /**
     * Whether a block is part of the land (or grew on it) rather than something built. The plants in the tag {@code snow_ground}
     * (berry bushes, mushrooms, cane, tall flowers) are never ground: they stand there so that snow lies up to them as to any
     * other wild neighbour, and not one layer deep as beside something built.
     */
    public static boolean wild(BlockState s) {
        return s.isAir() || s.is(GROUND) || s.is(Blocks.SNOW) || s.is(COVERS) || s.getBlock() instanceof GroundDecorBlock
                || s.canBeReplaced();
    }

    /**
     * The first free block above the ground of a column. The height map takes the branches of a living tree for ground: from
     * there it goes on down to what the tree stands over. Any other log counts as what it is, a floor under a log roof stays dry.
     */
    public static int foot(ChunkAccess chunk, int x, int z, BlockPos.MutableBlockPos p) {
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
        BlockState s = chunk.getBlockState(p.set(x, y - 1, z));
        if (!(s.getBlock() instanceof LivingWoodBlock)) return y;
        for (int low = chunk.getMinY() + 1; y > low && s.getFluidState().isEmpty()
                && (s.getBlock() instanceof LivingWoodBlock || s.is(BlockTags.LEAVES) || !s.blocksMotion()); ) {
            s = chunk.getBlockState(p.set(x, --y - 1, z));
        }
        return y;
    }

    /** The top ground block of a column as {@link SnowShape} reads it: its height times 4, plus what it is. */
    static int ground(ChunkAccess chunk, int x, int z, BlockPos.MutableBlockPos p) {
        int y = foot(chunk, x, z, p) - 1;
        BlockState s = chunk.getBlockState(p.set(x, y, z));
        if (!s.getFluidState().isEmpty() || s.is(BlockTags.LOGS)) return y << 2 | SnowShape.NONE;
        if (!wild(s)) return y << 2 | SnowShape.BUILT;
        BlockState on = chunk.getBlockState(p.set(x, y + 1, z));
        // (turf over a hollow is a roof, or the floor over a cellar)
        if (on.isAir() || on.is(Blocks.SNOW) || hides(on) > 0) return y << 2 | (chunk.getBlockState(p.set(x, y - 1, z)).isAir() ? SnowShape.BUILT : SnowShape.LAND);
        if (on.is(BlockTags.LOGS)) return y + 1 << 2 | SnowShape.NONE;   // a low branch
        return wild(on) ? y << 2 | SnowShape.TAKEN : y + 1 << 2 | SnowShape.BUILT;
    }

    static BlockState snow(int layers) {
        return Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
    }

    static int layers(BlockState s) {
        return s.is(Blocks.SNOW) ? s.getValue(SnowLayerBlock.LAYERS) : 0;
    }

    /** The block below as it looks with or without snow on it (grass, podzol, mycelium). */
    static BlockState under(BlockState below, boolean snowy) {
        return below.hasProperty(SnowyBlock.SNOWY) && below.getValue(SnowyBlock.SNOWY) != snowy
                ? below.setValue(SnowyBlock.SNOWY, snowy) : below;
    }
}
