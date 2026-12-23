package com.github.xandergos.terraindiffusionmc.smooth;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseCoralWallFanBlock;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CarpetBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.MossyCarpetBlock;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.RedstoneWallTorchBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Which blocks are natural ground, by block tags that data packs can change. */
public final class SmoothRules {
    private static final Logger LOG = LoggerFactory.getLogger(SmoothRules.class);
    /** Natural ground that is drawn as one surface; the part of it that is rock and keeps its edges. */
    public static final TagKey<Block> GROUND = tag("smooth_ground"), ROCK = tag("smooth_rock");
    /** Leaves, which get a surface of their own where they are drawn; they are walked on as cubes. */
    public static final TagKey<Block> LEAVES = tag("smooth_leaves");
    /** Blocks with a body of their own that ground does not have to meet: it may move beside and below them. */
    public static final TagKey<Block> BESIDE = tag("smooth_beside");
    /** Blocks drawn as ground that things sink into: they keep their own body. */
    public static final TagKey<Block> SOFT = tag("smooth_soft");
    /** Blocks without a body that need level ground under them all the same, as rails. */
    public static final TagKey<Block> LEVEL = tag("smooth_level");
    /** Ground that is built with too: rounded only as part of thick ground; of these, what has to have other ground mixed in. */
    public static final TagKey<Block> THICK = tag("smooth_thick"), MIXED = tag("smooth_mixed");

    /** Counts the times the answers were thrown away; never 0. */
    private static volatile int round = 1;
    /** What the tags hold in our own files, for a server that does not know them; made when needed. */
    private static volatile Map<TagKey<Block>, Set<Block>> own;

    private SmoothRules() {
    }

    private static TagKey<Block> tag(String name) {
        return TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, name));
    }

    /** The {@link SmoothCells} bits of a block. From any thread. */
    public static int bits(BlockState state) {
        SmoothState s = (SmoothState) (Object) state;
        int known = s.terrainDiffusion$smooth(), now = round;
        if (known >>> 12 != now) {
            known = now << 12 | find(state) | (Fluids.WATER.isSame(state.getFluidState().getType()) ? SmoothCells.WATER : 0);
            s.terrainDiffusion$smooth(known);
        }
        return known & 0xFFF;
    }

    /** The tags were loaded: everything is looked up again. */
    static void changed() {
        own = null;
        round = round + 1 & 0xFFFFF | 1;
    }

    /** Whether a block fills its cube but for a little at the top, as a trodden path. */
    public static boolean almostFull(BlockState state) {
        VoxelShape shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) >= 0.875 && shape.max(Direction.Axis.Y) <= 1 && Block.isFaceFull(shape, Direction.DOWN)
                && shape.toAabbs().size() == 1;
    }

    private static int find(BlockState state) {
        if (state.isAir()) {
            return 0;
        }
        try {
            if (state.getBlock() instanceof SnowLayerBlock) {
                // the lowest layer is no hindrance to feet, as in the game
                return (state.getValue(SnowLayerBlock.LAYERS) - 1) * SmoothCells.SNOW;
            }
            boolean full = state.isSolidRender();
            if (!full && is(state, LEAVES)) {
                return SmoothCells.LEAF;
            }
            if (!full && is(state, SOFT)) {
                return SmoothCells.SOLID | SmoothCells.SOFT;
            }
            if (is(state, BESIDE)) {
                return 0;
            }
            if ((full || almostFull(state)) && is(state, GROUND)) {
                return SmoothCells.SOLID | SmoothCells.GROUND | (is(state, ROCK) ? SmoothCells.ROCK : 0)
                        | (is(state, MIXED) ? SmoothCells.THICK | SmoothCells.MIXED : is(state, THICK) ? SmoothCells.THICK : 0);
            }
            if (full) {
                return SmoothCells.SOLID | SmoothCells.PINS;
            }
            return is(state, LEVEL) || !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty() ? SmoothCells.PINS : 0;
        } catch (RuntimeException e) {
            // a block that has to see the world to know its shape
            return SmoothCells.PINS;
        }
    }

    /** Whether a block without a body stands on the ground, or hangs from it, and goes with it; not what {@link #clings}. */
    public static boolean stands(BlockState state) {
        Block b = state.getBlock();
        return !clings(state) && !(b instanceof LiquidBlock) && !state.isAir()
                && (b instanceof BigDripleafBlock || state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty());
    }

    /** Whether a block lies against the faces of the blocks around it: vines, lichen, fire, a torch on a wall. */
    public static boolean clings(BlockState state) {
        Block b = state.getBlock();
        return b instanceof VineBlock || b instanceof MultifaceBlock || b instanceof BaseFireBlock || b instanceof MossyCarpetBlock || hangs(state);
    }

    /** Whether a block hangs on one side of another: torches on a wall, fans of coral. */
    public static boolean hangs(BlockState state) {
        Block b = state.getBlock();
        return b instanceof WallTorchBlock || b instanceof RedstoneWallTorchBlock || b instanceof BaseCoralWallFanBlock;
    }

    /** Whether a block that {@link #clings} is held by the block at a side of it. */
    public static boolean holds(BlockState state, Direction side) {
        if (hangs(state)) {
            return state.getValue(BlockStateProperties.HORIZONTAL_FACING) == side.getOpposite();
        }
        return switch (state.getBlock()) {
            case MultifaceBlock b -> MultifaceBlock.hasFace(state, side);
            case VineBlock b -> side != Direction.DOWN && state.getValue(VineBlock.getPropertyForFace(side));
            default -> side == Direction.DOWN;
        };
    }

    /** Whether a block lies flat on the whole top of the one below: snow, a carpet. */
    public static boolean lies(BlockState state) {
        return state.getBlock() instanceof SnowLayerBlock || state.getBlock() instanceof CarpetBlock || state.getBlock() instanceof MossyCarpetBlock;
    }

    /** Whether a block is snow that lies on a block full of snow, the {@link SmoothCells} bits of the one below. */
    public static boolean piled(BlockState state, int below) {
        return SmoothCells.snow(below) == SmoothCells.FULL && state.getBlock() instanceof SnowLayerBlock;
    }

    private static boolean is(BlockState state, TagKey<Block> tag) {
        return BuiltInRegistries.BLOCK.get(GROUND).isPresent() ? state.is(tag) : own().get(tag).contains(state.getBlock());
    }

    private static Map<TagKey<Block>, Set<Block>> own() {
        Map<TagKey<Block>, Set<Block>> all = own;
        if (all == null) {
            all = new HashMap<>();
            for (TagKey<Block> tag : new TagKey[]{GROUND, ROCK, LEAVES, SOFT, BESIDE, LEVEL, THICK, MIXED}) {
                Set<Block> blocks = new HashSet<>();
                read(tag.location(), blocks);
                all.put(tag, blocks);
            }
            own = all;
        }
        return all;
    }

    private static void read(Identifier tag, Set<Block> to) {
        String file = "/data/" + tag.getNamespace() + "/tags/block/" + tag.getPath() + ".json";
        try (InputStream in = SmoothRules.class.getResourceAsStream(file)) {
            if (in == null) {
                return;
            }
            Reader text = new InputStreamReader(in, StandardCharsets.UTF_8);
            for (JsonElement e : JsonParser.parseReader(text).getAsJsonObject().getAsJsonArray("values")) {
                String name = e.isJsonObject() ? e.getAsJsonObject().get("id").getAsString() : e.getAsString();
                if (!name.startsWith("#")) {
                    BuiltInRegistries.BLOCK.getOptional(Identifier.parse(name)).ifPresent(to::add);
                } else if (name.startsWith("#" + TerrainDiffusionMc.MOD_ID + ":")) {
                    read(Identifier.parse(name.substring(1)), to);
                } else {
                    BuiltInRegistries.BLOCK.get(TagKey.create(Registries.BLOCK, Identifier.parse(name.substring(1))))
                            .ifPresent(blocks -> blocks.stream().map(Holder::value).forEach(to::add));
                }
            }
        } catch (java.io.IOException | RuntimeException e) {
            LOG.warn("Could not read the block tag {}", tag, e);
        }
    }
}
