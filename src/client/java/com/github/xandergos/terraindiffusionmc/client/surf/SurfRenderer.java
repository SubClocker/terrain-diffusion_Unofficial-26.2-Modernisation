package com.github.xandergos.terraindiffusionmc.client.surf;

import com.github.xandergos.terraindiffusionmc.TerrainDiffusionMc;
import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Draws the surf's sheet ({@link SurfMesh}) just before the translucent terrain, writing depth: the still water's blocks
 * behind it fail the depth test, so the sheet is the water's surface where it lies. With a shader pack that knows it (the
 * mod's patched Photon) it runs in the pack's water program, else in the mod's own shader (assets, core/surf), which
 * continues the look of the game's water. Other packs do not get it.
 */
final class SurfRenderer {
    private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");
    private static final int BUFFERS = 3;

    /** The sheet; and its depth alone, so that the game's blending meets only the surface in front. */
    private static RenderPipeline pipeline, depthOnly;
    private static final GpuBuffer[] VERTICES = new GpuBuffer[BUFFERS], INDICES = new GpuBuffer[BUFFERS];
    private static int next;
    /** The {@link SurfManager.Frame#number} of the surface in the buffers. */
    private static long uploaded;
    private static int current = -1;
    private static java.util.concurrent.Future<byte[][]> patternJob;
    private static GpuTextureView patternView;

    private SurfRenderer() {
    }

    static void init() {
        LevelRenderEvents.BEFORE_TRANSLUCENT_TERRAIN.register(SurfRenderer::render);
    }

    private static RenderPipeline pipeline() {
        if (pipeline != null) return pipeline;
        Identifier shader = Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "core/surf");
        // the same bytes either way; Iris tells formats apart by identity
        VertexFormat format = IRIS ? SurfIris.format() : VertexFormat.builder(0)
                .addAttribute("Position", GpuFormat.RGB32_FLOAT).addAttribute("Color", GpuFormat.RGBA8_UNORM)
                .addAttribute("UV0", GpuFormat.RG32_FLOAT).addAttribute("UV2", GpuFormat.RG16_SINT)
                .addAttribute("Normal", GpuFormat.RGBA8_SNORM).addAttribute("mc_Entity", GpuFormat.RG16_SINT)
                .addAttribute("mc_midTexCoord", GpuFormat.RG32_FLOAT).addAttribute("at_tangent", GpuFormat.RGBA8_SNORM)
                .addAttribute("at_midBlock", GpuFormat.RGBA8_SNORM).build();
        pipeline = build(shader, shader, format, "pipeline/surf", new ColorTargetState(BlendFunction.TRANSLUCENT));
        depthOnly = build(shader, Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, "core/surf_depth"), format, "pipeline/surf_depth", new ColorTargetState(Optional.empty(), GpuFormat.RGBA8_UNORM, ColorTargetState.WRITE_NONE));
        if (IRIS) SurfIris.assign(pipeline);
        return pipeline;
    }

    private static RenderPipeline build(Identifier shader, Identifier fragment, VertexFormat format, String name, ColorTargetState colour) {
        return RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath(TerrainDiffusionMc.MOD_ID, name))
                .withBindGroupLayout(BindGroupLayouts.GLOBALS)
                .withBindGroupLayout(BindGroupLayouts.MATRICES_PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.FOG)
                .withBindGroupLayout(BindGroupLayouts.SAMPLER0_SAMPLER1_SAMPLER2)
                .withVertexShader(shader).withFragmentShader(fragment)
                .withVertexBinding(0, format)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withColorTargetState(colour)
                .withDepthStencilState(DepthStencilState.DEFAULT)
                .withCull(false)
                .build();
    }

    /** Whether the way the world is drawn now has a place for the surf: the game's own, or a pack that knows it. */
    static boolean canDraw() {
        return !IRIS || !SurfIris.packInUse() || SurfIris.packKnows();
    }

    /** Whether a shader pack in use reads the rivers' surface and draws the surf. */
    static boolean packKnows() {
        return IRIS && SurfIris.packKnows();
    }

    /** Whether the game draws the world itself, without a shader pack. */
    static boolean vanilla() {
        return !IRIS || !SurfIris.packInUse();
    }

    static int waterId() {
        return IRIS && SurfIris.packInUse() ? SurfIris.waterId() : 0;
    }

    private static TextureAtlasSprite sprite() {
        return Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(Fluids.WATER.defaultFluidState()).stillMaterial().sprite();
    }

    /** The middle of the water's sprite in the block atlas. */
    static float[] waterSprite() {
        TextureAtlasSprite s = sprite();
        return new float[]{0.5f * (s.getU0() + s.getU1()), 0.5f * (s.getV0() + s.getV1())};
    }

    private static void render(LevelRenderContext context) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (!SurfManager.wanted(mc.level)) return;
            Vec3 eye = mc.gameRenderer.mainCamera().position();
            SurfManager.Frame f = SurfManager.frame(mc.gameRenderer.mainCamera());
            if (f == null || f.data.indexCount == 0) return;
            if (vanilla() && !patterns()) return;
            if (f.number != uploaded || current < 0) upload(f);
            draw(mc, f.data, eye);
        } catch (RuntimeException | LinkageError e) {
            // (no wave is worth the game)
            SurfManager.fail(e);
        }
    }

    /** Whether the foam's patterns for the mod's own shader are there; asks for them the first time. */
    private static boolean patterns() {
        if (patternView != null) return true;
        if (patternJob == null) patternJob = SurfManager.work(SurfPatterns::make);
        if (!patternJob.isDone()) return false;
        byte[][] levels = SurfManager.result(patternJob);
        patternJob = null;
        if (levels == null) {
            SurfManager.fail(new IllegalStateException("no foam patterns"));   // (a job that failed has said why)
            return false;
        }
        GpuTexture t = RenderSystem.getDevice().createTexture(() -> "terrain diffusion foam patterns", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                GpuFormat.RGBA8_UNORM, SurfPatterns.SIZE, SurfPatterns.SIZE, 1, SurfPatterns.LEVELS);
        for (int l = 0; l < SurfPatterns.LEVELS; l++) {
            ByteBuffer b = MemoryUtil.memAlloc(levels[l].length).put(levels[l]).flip();
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(t, b, l, 0, 0, 0, SurfPatterns.SIZE >> l, SurfPatterns.SIZE >> l);
            MemoryUtil.memFree(b);
        }
        patternView = RenderSystem.getDevice().createTextureView(t);
        return true;
    }

    private static void upload(SurfManager.Frame f) {
        next = (next + 1) % BUFFERS;
        VERTICES[next] = store(VERTICES[next], GpuBuffer.USAGE_VERTEX, "surf vertices", f.data.vertices);
        INDICES[next] = store(INDICES[next], GpuBuffer.USAGE_INDEX, "surf indices", f.data.indices);
        current = next;
        uploaded = f.number;
    }

    private static GpuBuffer store(GpuBuffer b, int usage, String name, ByteBuffer data) {
        if (b == null || b.size() < data.remaining()) {
            if (b != null) b.close();
            b = RenderSystem.getDevice().createBuffer(() -> "terrain diffusion " + name, usage | GpuBuffer.USAGE_COPY_DST, Math.max(1 << 18, data.remaining() * 3L / 2));
        }
        RenderSystem.getDevice().createCommandEncoder().writeToBuffer(b.slice(0, data.remaining()), data);
        return b;
    }

    private static void draw(Minecraft mc, SurfVertices d, Vec3 eye) {
        RenderPipeline p = pipeline();
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrixCopy())
                .translate((float) (d.originX - eye.x), (float) (d.originY - eye.y), (float) (d.originZ - eye.z));
        // what the mod's own shader needs besides: the water's texture in the atlas, the noise's place in the world, the clock
        TextureAtlasSprite s = sprite();
        double wrapX = d.originX - Math.floor(d.originX / 256) * 256, wrapZ = d.originZ - Math.floor(d.originZ / 256) * 256;
        // (a pack takes the texture matrix for what it is)
        Matrix4f extra = packKnows() ? new Matrix4f() : new Matrix4f(
                s.getU0(), s.getV0(), s.getU1() - s.getU0(), s.getV1() - s.getV0(),
                (float) wrapX, (float) wrapZ, (float) (SurfManager.clock() % 1000), ClientSettings.waveFoam() ? 1f : 0f,
                (float) (d.originX - eye.x), (float) (d.originY - eye.y), (float) (d.originZ - eye.z), 0f,
                0f, 0f, 0f, 1f);
        GpuBufferSlice transforms = RenderSystem.getDynamicUniforms().writeTransform(view, new Vector4f(1f, 1f, 1f, 1f), new Vector3f(), extra);
        AbstractTexture blocks = mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
        RenderTarget target = ChunkSectionLayerGroup.TRANSLUCENT.outputTarget();
        GpuTextureView colour = RenderSystem.outputColorTextureOverride != null ? RenderSystem.outputColorTextureOverride : target.getColorTextureView();
        GpuTextureView depth = RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride : target.getDepthTextureView();
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                .createRenderPass(() -> "terrain diffusion surf", colour, Optional.empty(), depth, OptionalDouble.empty())) {
            for (int i = vanilla() ? 0 : 1; i < 2; i++) {
                pass.setPipeline(i == 0 ? depthOnly : p);
                RenderSystem.bindDefaultUniforms(pass);
                pass.setUniform("DynamicTransforms", transforms);
                pass.bindTexture("Sampler0", blocks.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST, true));
                pass.bindTexture("Sampler1", patternView != null ? patternView : blocks.getTextureView(), RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR, true));
                pass.bindTexture("Sampler2", mc.gameRenderer.levelLightmap(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                pass.setVertexBuffer(0, VERTICES[current].slice());
                pass.setIndexBuffer(INDICES[current], IndexType.INT);
                pass.drawIndexed(d.indexCount, 1, 0, 0, 0);
            }
        }
    }
}
