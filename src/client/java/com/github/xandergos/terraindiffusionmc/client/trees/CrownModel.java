package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.CrownBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownKind;
import com.github.xandergos.terraindiffusionmc.trees.core.CrownMesh;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableMesh;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** The model of a crown of big leaves: every leaf is drawn from the one block it grows from ({@link CrownMesh}). */
final class CrownModel implements BlockStateModel {
    private static final ThreadLocal<CrownMesh> MESH = ThreadLocal.withInitial(CrownMesh::new);

    private final BlockState state;
    private final CrownKind kind;
    private final int size;
    private final TextureAtlasSprite[] pictures;
    private final Material.Baked particle;
    private volatile List<BlockStateModelPart> alone;

    private CrownModel(BlockState state, TextureAtlasSprite[] pictures, Material.Baked particle) {
        this.state = state;
        this.kind = CrownBlock.kind(state);
        this.size = state.getValue(CrownBlock.SIZE);
        this.pictures = pictures;
        this.particle = particle;
    }

    /** Draws the crown at pos, bound to the stem under it. */
    void draw(BlockGetter level, BlockPos pos, CrownMesh.Sink sink) {
        float[] at = new float[4];
        WoodModel.heart(level, pos, at);
        MESH.get().emit(kind, size, pos.asLong() * 31 + 17, at[0], at[1], at[2], at[3], sink);
    }

    TextureAtlasSprite picture(int i) {
        return pictures[i];
    }

    @Override
    public void emitQuads(QuadEmitter out, BlockAndTintGetter level, BlockPos pos, BlockState s, RandomSource random,
                          Predicate<@Nullable Direction> cull) {
        draw(level, pos, (xyz, uv, nx, ny, nz, picture, colour) -> {
            TextureAtlasSprite sprite = pictures[picture];
            for (int i = 0; i < 4; i++) {
                out.pos(i, xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2]);
                out.uv(i, sprite.getU(uv[i * 2] / 16f), sprite.getV(uv[i * 2 + 1] / 16f));
                out.color(i, 0xFF000000 | colour);
                out.normal(i, nx, ny, nz);
            }
            out.chunkLayer(ChunkSectionLayer.CUTOUT).ambientOcclusion(TriState.FALSE).tintIndex(-1).cullFace(null).emit();
        });
    }

    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState s, RandomSource random) {
        return null;
    }

    @Override
    public void collectParts(RandomSource random, List<BlockStateModelPart> output) {
        List<BlockStateModelPart> a = alone;
        if (a == null) {
            MutableMesh mesh = Renderer.get().mutableMesh();
            emitQuads(mesh.emitter(), BlockAndTintGetter.EMPTY, BlockPos.ZERO, state, random, d -> false);
            List<BakedQuad> quads = new ArrayList<>();
            mesh.forEach(q -> quads.add(q.toBakedQuad(pictures[0])));
            a = List.of(new WoodModel.Part(List.copyOf(quads), particle));
            alone = a;
        }
        output.addAll(a);
    }

    @Override
    public Material.Baked particleMaterial() {
        return particle;
    }

    @Override
    public int materialFlags() {
        return 0;
    }

    record Unbaked() implements BlockStateModel.UnbakedRoot {
        @Override
        public BlockStateModel bake(BlockState state, ModelBaker baker) {
            TextureAtlasSprite[] p = new TextureAtlasSprite[CrownSprites.CROWN.length];
            for (int i = 0; i < p.length; i++) p[i] = baker.materials().get(new Material(CrownSprites.CROWN[i]), () -> "terrain-diffusion-mc crowns").sprite();
            return new CrownModel(state, p, baker.materials().get(new Material(Identifier.withDefaultNamespace("block/jungle_leaves")), () -> "terrain-diffusion-mc crowns"));
        }

        @Override
        public Object visualEqualityGroup(BlockState state) {
            return state;
        }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) {
        }
    }
}
