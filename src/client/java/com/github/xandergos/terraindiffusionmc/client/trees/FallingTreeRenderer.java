package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.trees.FallingTree;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.BranchMesh;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Draws a falling tree: its cells are meshed once, then only turned. */
final class FallingTreeRenderer extends EntityRenderer<FallingTree, FallingTreeRenderer.State> {
    static final class State extends EntityRenderState {
        Mesh mesh;
        float at, dirX, dirZ;
        boolean tilt;
        int light;
    }

    /** Vertices (x, y, z, u, v, normal) and their colours. */
    private record Mesh(float[] v, int[] colour) {
    }

    private static final int STRIDE = 8;
    private final Map<FallingTree, Mesh> meshes = new WeakHashMap<>();

    FallingTreeRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public boolean shouldRender(FallingTree tree, Frustum frustum, double x, double y, double z) {
        return tree.fall() != null && tree.shouldRender(x, y, z) && frustum.isVisible(tree.reach());
    }

    @Override
    public void extractRenderState(FallingTree tree, State state, float partial) {
        super.extractRenderState(tree, state, partial);
        FallingTree.Fall f = tree.fall();
        if (f == null) {
            state.mesh = null;
            return;
        }
        state.mesh = meshes.computeIfAbsent(tree, t -> mesh(t, f));
        state.at = tree.at(partial);
        state.dirX = f.dirX();
        state.dirZ = f.dirZ();
        state.tilt = f.tilt();
        BlockPos p = tree.blockPosition().above((int) Math.min(6, f.length()));
        state.light = LightCoordsUtil.pack(tree.level().getBrightness(LightLayer.BLOCK, p), tree.level().getBrightness(LightLayer.SKY, p));
    }

    @Override
    public void submit(State state, PoseStack stack, SubmitNodeCollector out, CameraRenderState camera) {
        Mesh m = state.mesh;
        if (m == null) return;
        stack.pushPose();
        if (state.tilt) {
            // about the horizontal line across the way it falls, through the hinge
            stack.mulPose(new org.joml.Quaternionf().rotationAxis(state.at, state.dirZ, 0, -state.dirX));
        } else {
            stack.translate(0, -state.at, 0);
        }
        int light = state.light;
        out.submitCustomGeometry(stack, RenderTypes.entityCutout(TextureAtlas.LOCATION_BLOCKS), (pose, buffer) -> {
            float[] v = m.v;
            for (int i = 0, k = 0; i < m.colour.length; i++, k += STRIDE) {
                buffer.addVertex(pose, v[k], v[k + 1], v[k + 2]).setColor(m.colour[i]).setUv(v[k + 3], v[k + 4])
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, v[k + 5], v[k + 6], v[k + 7]);
            }
        });
        stack.popPose();
        super.submit(state, stack, out, camera);
    }

    /** The tree on its own, as a level. */
    private record Cells(Long2ObjectOpenHashMap<BlockState> map) implements BlockGetter {
        @Override
        public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            BlockState s = map.get(pos.asLong());
            return s == null ? Blocks.AIR.defaultBlockState() : s;
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 512;
        }

        @Override
        public int getMinY() {
            return -256;
        }
    }

    private static Mesh mesh(FallingTree tree, FallingTree.Fall f) {
        Long2ObjectOpenHashMap<BlockState> map = new Long2ObjectOpenHashMap<>();
        for (int i = 0; i < f.cells().length; i++) {
            int c = f.cells()[i];
            map.put(BlockPos.asLong(FallingTree.Fall.x(c), FallingTree.Fall.y(c), FallingTree.Fall.z(c)), f.states()[i]);
        }
        Cells cells = new Cells(map);
        FloatArrayList v = new FloatArrayList();
        IntArrayList colour = new IntArrayList();
        Minecraft mc = Minecraft.getInstance();
        BlockPos at = tree.blockPosition();
        List<BlockStateModelPart> parts = new ArrayList<>();
        RandomSource random = RandomSource.create();
        for (int i = 0; i < f.cells().length; i++) {
            int c = f.cells()[i];
            BlockPos p = new BlockPos(FallingTree.Fall.x(c), FallingTree.Fall.y(c), FallingTree.Fall.z(c));
            BlockState s = f.states()[i];
            float ox = p.getX() - 0.5f, oy = p.getY(), oz = p.getZ() - 0.5f;
            BlockStateModel model = mc.getModelManager().getBlockStateModelSet().get(s);
            if (model instanceof CrownModel crown) {
                crown.draw(cells, p, (xyz, uv, nx, ny, nz, picture, tint) -> {
                    TextureAtlasSprite t = crown.picture(picture);
                    for (int k = 0; k < 4; k++) {
                        vertex(v, ox + xyz[k * 3], oy + xyz[k * 3 + 1], oz + xyz[k * 3 + 2], t.getU(uv[k * 2] / 16f), t.getV(uv[k * 2 + 1] / 16f), nx, ny, nz);
                        colour.add(0xFF000000 | tint);
                    }
                });
                continue;
            }
            if (s.getBlock() instanceof LivingWoodBlock b) {
                TextureAtlasSprite bark = model.particleMaterial().sprite(), end = model instanceof WoodModel w ? w.end() : bark;
                int tint = 0xFF000000 | b.wood.tint;
                WoodModel.draw(cells, p, LivingWoodBlock.packed(s), (xyz, uv, nx, ny, nz, texture) -> {
                    TextureAtlasSprite t = texture == BranchMesh.BARK ? bark : end;
                    for (int k = 0; k < 4; k++) {
                        vertex(v, ox + xyz[k * 3], oy + xyz[k * 3 + 1], oz + xyz[k * 3 + 2], t.getU(uv[k * 2] / 16f), t.getV(uv[k * 2 + 1] / 16f), nx, ny, nz);
                        colour.add(tint);
                    }
                });
                continue;
            }
            parts.clear();
            model.collectParts(random, parts);
            for (BlockStateModelPart part : parts) {
                for (int d = -1; d < 6; d++) {
                    Direction dir = d < 0 ? null : Direction.from3DDataValue(d);
                    if (dir != null && (cells.getBlockState(p.relative(dir)).getBlock() instanceof LeavesBlock) && d % 2 == 0) continue;
                    for (BakedQuad q : part.getQuads(dir)) {
                        int tint = q.materialInfo().isTinted() ? tint(mc, s, tree, at.offset(p), q.materialInfo().tintIndex()) : -1;
                        for (int k = 0; k < 4; k++) {
                            Vector3fc w = q.position(k);
                            long uv = q.packedUV(k);
                            vertex(v, ox + w.x(), oy + w.y(), oz + w.z(), net.minecraft.client.model.geom.builders.UVPair.unpackU(uv),
                                    net.minecraft.client.model.geom.builders.UVPair.unpackV(uv), q.direction().getStepX(), q.direction().getStepY(), q.direction().getStepZ());
                            colour.add(tint);
                        }
                    }
                }
            }
        }
        return new Mesh(v.toFloatArray(), colour.toIntArray());
    }

    private static int tint(Minecraft mc, BlockState s, FallingTree tree, BlockPos pos, int index) {
        var source = mc.getBlockColors().getTintSource(s, index);
        if (source == null) return -1;
        return 0xFF000000 | (tree.level() instanceof net.minecraft.client.multiplayer.ClientLevel l ? source.colorInWorld(s, l, pos) : source.color(s));
    }

    private static void vertex(FloatArrayList v, float x, float y, float z, float u, float w, float nx, float ny, float nz) {
        v.add(x);
        v.add(y);
        v.add(z);
        v.add(u);
        v.add(w);
        v.add(nx);
        v.add(ny);
        v.add(nz);
    }
}
