package com.github.xandergos.terraindiffusionmc.client.smooth;

import com.github.xandergos.terraindiffusionmc.client.foliage.GroundSurface;
import com.github.xandergos.terraindiffusionmc.smooth.LevelCells;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothLevel;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothPayload;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothRules;
import com.github.xandergos.terraindiffusionmc.smooth.SmoothTerrain;
import com.github.xandergos.terraindiffusionmc.smooth.SurfaceShape;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelModifier;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Draws natural ground as one smooth surface: the blocks' own models with their corners moved, so textures,
 * tints and resource packs stay as they are. The models of all full blocks and of what may stand on them are
 * wrapped when they are made; the block tags decide while chunk sections are built.
 */
public final class SmoothDrawing {
    private static final Logger LOG = LoggerFactory.getLogger(SmoothDrawing.class);
    /** Blocks whose top is another matter than their body. */
    private static final Set<Block> TURF = Set.of(Blocks.GRASS_BLOCK, Blocks.PODZOL, Blocks.MYCELIUM, Blocks.CRIMSON_NYLIUM, Blocks.WARPED_NYLIUM,
            Blocks.DIRT_PATH);
    /** How far from a changed block sections have to be built again: grass and light look one block further than the surface. */
    private static final int AROUND = SurfaceShape.REACH + 1;

    private SmoothDrawing() {
    }

    public static void init() {
        ModelLoadingPlugin.register(plugin -> plugin.modifyBlockModelAfterBake()
                .register(ModelModifier.WRAP_LAST_PHASE, (model, context) -> wrap(model, context.state())));
        GroundSurface.set(new SmoothSurface());
        ClientPlayNetworking.registerGlobalReceiver(SmoothPayload.TYPE, (p, context) -> {
            SmoothTerrain.serverSolid(p.solid());
            answer();
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> SmoothTerrain.serverSolid(false));
        SmoothTerrain.listen(SmoothDrawing::changed);
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> LevelCells.changedChunk(level, chunk.getPos().x(), chunk.getPos().z()));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> LevelCells.changedChunk(level, chunk.getPos().x(), chunk.getPos().z()));
    }

    /** Switches smooth terrain and draws the world anew. */
    public static void mode(SmoothTerrain.Mode mode) {
        SmoothTerrain.mode(mode);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) {
            ((SmoothLevel) mc.level).terrainDiffusion$cells().changedAll();
            mc.levelExtractor.allChanged();
            answer();
        }
    }

    /** Draws the world anew after another setting changed. */
    public static void redraw() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && SmoothTerrain.mode() != SmoothTerrain.Mode.OFF) {
            mc.levelExtractor.allChanged();
        }
    }

    /** Tells the server whether this player walks on the surface. */
    private static void answer() {
        if (ClientPlayNetworking.canSend(SmoothPayload.TYPE)) {
            ClientPlayNetworking.send(new SmoothPayload(SmoothTerrain.mode() == SmoothTerrain.Mode.SOLID));
        }
    }

    private static void changed(Level level, int x, int y, int z) {
        Minecraft mc = Minecraft.getInstance();
        if (level == mc.level && mc.isSameThread()) {
            mc.levelExtractor.setBlocksDirty(x - AROUND, y - AROUND, z - AROUND, x + AROUND, y + AROUND, z + AROUND);
        }
    }

    private static BlockStateModel wrap(BlockStateModel model, BlockState state) {
        try {
            if (state.isAir()) {
                return model;
            }
            if (SmoothRules.clings(state)) {
                return new ClingingModel(model, state);
            }
            if (SmoothRules.lies(state)) {
                return new StandingModel(model, true);
            }
            if (state.isSolidRender() || state.getBlock() instanceof LeavesBlock || cube(state) || SmoothRules.almostFull(state)) {
                return new SmoothModel(model, TURF.contains(state.getBlock()) ? turf(model) : null);
            }
            if (SmoothRules.stands(state)) {
                return new StandingModel(model, false);
            }
        } catch (RuntimeException e) {
            LOG.warn("{} stays as it is on smooth ground", state, e);
        }
        return model;
    }

    /** Whether a block that shows what is behind it fills its cube, as powder snow. */
    private static boolean cube(BlockState state) {
        return !state.canOcclude() && Block.isShapeFullBlock(state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
    }

    /** The pictures of the top and of the soil below it. */
    private static SmoothFaces.@Nullable Turf turf(BlockStateModel model) {
        List<BlockStateModelPart> parts = new ArrayList<>();
        model.collectParts(RandomSource.create(42L), parts);
        BakedQuad.MaterialInfo top = null, soil = null;
        for (BlockStateModelPart part : parts) {
            for (BakedQuad q : part.getQuads(Direction.UP)) {
                if (top == null || q.materialInfo().isTinted() && !top.isTinted()) {
                    top = q.materialInfo();
                }
            }
            // a path's top lies a little below the edge of its block
            for (BakedQuad q : top == null ? part.getQuads(null) : List.<BakedQuad>of()) {
                top = q.direction() == Direction.UP ? q.materialInfo() : top;
            }
            for (BakedQuad q : part.getQuads(Direction.DOWN)) {
                if (soil == null) {
                    soil = q.materialInfo();
                }
            }
        }
        return top == null || soil == null ? null : new SmoothFaces.Turf(top.sprite(), top.tintIndex(), soil.sprite(), false);
    }
}
