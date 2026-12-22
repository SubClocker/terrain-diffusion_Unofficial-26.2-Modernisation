package com.github.xandergos.terraindiffusionmc.client.trees;

import com.github.xandergos.terraindiffusionmc.client.foliage.GroundSurface;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWood;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.BranchMesh;
import com.github.xandergos.terraindiffusionmc.trees.core.Wood;
import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableMesh;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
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
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The model of a cell of living wood: its surface is built from the cells round it when the chunk is meshed
 * ({@link BranchMesh}). Renderers that only know models without surroundings (far terrain of other mods, particles)
 * get the piece as it looks on its own.
 */
public final class WoodModel implements BlockStateModel {
    private static final ThreadLocal<Mesher> MESHER = ThreadLocal.withInitial(Mesher::new);

    private final BlockState state;
    private final int packed;
    private final Material.Baked bark, end;
    private final int colour;
    private volatile List<BlockStateModelPart> alone;

    private WoodModel(BlockState state, Material.Baked bark, Material.Baked end) {
        this.state = state;
        this.packed = LivingWoodBlock.packed(state);
        this.bark = bark;
        this.end = end;
        this.colour = 0xFF000000 | ((LivingWoodBlock) state.getBlock()).wood.tint;
    }

    /** The world round a cell as the mesh builder sees it. */
    private static final class Mesher implements BranchMesh.View {
        final BranchMesh mesh = new BranchMesh();
        final BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        BlockGetter level;

        private final Wood.Cells raw = (x, y, z) -> LivingWoodBlock.packed(level.getBlockState(p.set(x, y, z)));

        @Override
        public int wood(int x, int y, int z) {
            return Wood.joined(raw, x, y, z, raw.wood(x, y, z));
        }

        @Override
        public boolean solid(int x, int y, int z) {
            BlockState s = level.getBlockState(p.set(x, y, z));
            return s.isSolid() && !(s.getBlock() instanceof LivingWoodBlock) && !(s.getBlock() instanceof LeavesBlock);
        }

        @Override
        public boolean leafy(int x, int y, int z) {
            return level.getBlockState(p.set(x, y, z)).getBlock() instanceof LeavesBlock;
        }

        /** The ground as the short grass has it too ({@link GroundSurface}): cubes, until something else is drawn. */
        @Override
        public float ground(int x, int y, int z, float px, float pz) {
            GroundSurface g = GroundSurface.get();
            if (g == GroundSurface.BLOCK_TOP) return 0f;
            int cx = Mth.floor(px), cz = Mth.floor(pz);
            return g.height(level, p.set(x + cx, y - 1, z + cz), px - cx, pz - cz) - 1f;
        }

        @Override
        public boolean ribbed(int wood) {
            return LivingWood.all().get(Wood.species(wood)).ribbed;
        }
    }

    /** Draws the cell at pos with the wood round it. */
    static void draw(BlockGetter level, BlockPos pos, int packed, BranchMesh.Sink sink) {
        Mesher m = MESHER.get();
        m.level = level;
        m.mesh.emit(m, pos.getX(), pos.getY(), pos.getZ(), Wood.joined(m.raw, pos.getX(), pos.getY(), pos.getZ(), packed), sink);
        m.level = null;
    }

    /** Where the leaves of the crown at pos spring from ({@link BranchMesh#heart}). */
    static void heart(BlockGetter level, BlockPos pos, float[] at) {
        Mesher m = MESHER.get();
        m.level = level;
        m.mesh.heart(m, pos.getX(), pos.getY(), pos.getZ(), at);
        m.level = null;
    }

    @Override
    public void emitQuads(QuadEmitter out, BlockAndTintGetter level, BlockPos pos, BlockState s, RandomSource random,
                          Predicate<@Nullable Direction> cull) {
        draw(level, pos, packed, (xyz, uv, nx, ny, nz, texture) -> {
            TextureAtlasSprite sprite = (texture == BranchMesh.BARK ? bark : end).sprite();
            for (int i = 0; i < 4; i++) {
                out.pos(i, xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2]);
                out.uv(i, sprite.getU(uv[i * 2] / 16f), sprite.getV(uv[i * 2 + 1] / 16f));
                out.color(i, colour);
                out.normal(i, nx, ny, nz);
            }
            out.chunkLayer(ChunkSectionLayer.SOLID).tintIndex(-1).cullFace(null).emit();
        });
    }

    @Override
    public @Nullable Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState s, RandomSource random) {
        return null;
    }

    TextureAtlasSprite end() {
        return end.sprite();
    }

    /** The piece without surroundings. */
    @Override
    public void collectParts(RandomSource random, List<BlockStateModelPart> output) {
        List<BlockStateModelPart> a = alone;
        if (a == null) {
            MutableMesh mesh = Renderer.get().mutableMesh();
            emitQuads(mesh.emitter(), BlockAndTintGetter.EMPTY, BlockPos.ZERO, state, random, d -> false);
            List<BakedQuad> quads = new ArrayList<>();
            mesh.forEach(q -> quads.add(q.toBakedQuad(bark.sprite())));
            a = List.of(new Part(List.copyOf(quads), bark));
            alone = a;
        }
        output.addAll(a);
    }

    record Part(List<BakedQuad> quads, Material.Baked particleMaterial) implements BlockStateModelPart {
        @Override
        public List<BakedQuad> getQuads(@Nullable Direction direction) {
            return direction == null ? quads : List.of();
        }

        @Override
        public boolean useAmbientOcclusion() {
            return true;
        }

        @Override
        public int materialFlags() {
            return 0;
        }
    }

    @Override
    public Material.Baked particleMaterial() {
        return bark;
    }

    @Override
    public int materialFlags() {
        return 0;
    }

    /** The recipe for the model of one state; states that differ only in water look the same. */
    record Unbaked(LivingWood wood) implements BlockStateModel.UnbakedRoot {
        @Override
        public BlockStateModel bake(BlockState state, ModelBaker baker) {
            return new WoodModel(state, material(baker, wood.bark), material(baker, wood.end));
        }

        private static Material.Baked material(ModelBaker baker, String name) {
            Identifier id = name.contains(":") ? Identifier.parse(name) : Identifier.withDefaultNamespace("block/" + name);
            return baker.materials().get(new Material(id), () -> "terrain-diffusion-mc living wood");
        }

        @Override
        public Object visualEqualityGroup(BlockState state) {
            // no two states are guaranteed to look the same: a change always redraws the chunk
            return state;
        }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) {
        }
    }
}
