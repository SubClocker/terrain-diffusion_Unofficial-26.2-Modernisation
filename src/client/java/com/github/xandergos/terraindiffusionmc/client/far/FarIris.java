package com.github.xandergos.terraindiffusionmc.client.far;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gl.framebuffer.GlFramebuffer;
import net.irisshaders.iris.gl.program.ProgramImages;
import net.irisshaders.iris.gl.program.ProgramSamplers;
import net.irisshaders.iris.gl.program.ProgramUniforms;
import net.irisshaders.iris.gl.sampler.GlSampler;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.gl.state.FogMode;
import net.irisshaders.iris.gl.texture.TextureType;
import net.irisshaders.iris.gl.uniform.DynamicUniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.samplers.IrisSamplers;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.CommonUniforms;
import net.irisshaders.iris.uniforms.SystemTimeUniforms;
import net.irisshaders.iris.uniforms.custom.CustomUniforms;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.Optional;

/**
 * Draws the distant land with Iris and a patched Photon. The pack brings the program ({@code td_photon_far_*.glsl}, in the
 * file every pack may have for far land), Iris gives its finished text, the pack's values and the buffer the ground's surface
 * goes into; the mod compiles it, draws a grid with it before the game's own ground, and keeps the depth in a texture of its
 * own: Iris hands the packs the game's depth turned around, too coarse beyond a few kilometres. Touched only with Iris.
 */
public final class FarIris {
    /** Cells along a side of the patch of ground that is drawn again and again; the vertex program has the same number. */
    static final int PATCH = 64;
    /** The near plane stands this part of the drawn chunks' distance away, and at least so far (blocks). */
    private static final float NEAR_PART = 0.4f, NEAR_LEAST = 8;
    /** The land begins to show this far before the chunks' edge, and does so fully this far before it (blocks). */
    private static final float JOIN_FROM = 28, JOIN_TO = 12;

    /** What was made for the pack in use, and for which. */
    private static IrisRenderingPipeline madeFor;
    private static Program program;
    private static GlFramebuffer target;
    private static int width, height;
    private static int depthTex, heightTex, colourTex, grid, gridIndices;
    private static FarRing[] uploaded;

    private static int matricesAt = Integer.MIN_VALUE;
    private static final Matrix4f PROJECTION = new Matrix4f(), INVERSE = new Matrix4f(), BEFORE = new Matrix4f();

    private FarIris() {
    }

    // --- what the pack's programs ask for ----------------------------------------------------------------------------

    /** The uniforms of td_photon_far.glsl and the two programs, for whichever program declares them. */
    public static void uniforms(DynamicUniformHolder uniforms) {
        UniformUpdateFrequency f = UniformUpdateFrequency.PER_FRAME;
        uniforms.uniformMatrix(f, "uFarProjection", () -> matrices(PROJECTION))
                .uniformMatrix(f, "uFarProjectionInv", () -> matrices(INVERSE))
                .uniformMatrix(f, "uFarProjectionPrev", () -> matrices(BEFORE))
                .uniform1i(f, "uFarDistance", FarIris::reach)
                .uniform2f(f, "uFarJoin", FarIris::join);
    }

    public static void samplers(SamplerHolder samplers) {
        if (samplers.hasSampler("uFarDepthTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, FarIris::depth, () -> GlSampler.NEAREST, "uFarDepthTex");
        if (samplers.hasSampler("uFarHeightTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> heightTex, () -> GlSampler.NEAREST, "uFarHeightTex");
        if (samplers.hasSampler("uFarColourTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> colourTex, () -> GlSampler.NEAREST, "uFarColourTex");
    }

    /** At least the chunks' distance, so the pack's own formulas have something to divide by. */
    private static int reach() {
        return Math.max(FarView.distance(), (int) FarView.chunks());
    }

    private static Vector2f join() {
        float c = FarView.chunks();
        return new Vector2f(c - JOIN_FROM, c - JOIN_TO);
    }

    /** The picture's projection with planes for far land; made anew with the first question of a frame. */
    private static Matrix4fc matrices(Matrix4f which) {
        int frame = SystemTimeUniforms.COUNTER.getAsInt();
        if (frame != matricesAt) {
            boolean first = matricesAt == Integer.MIN_VALUE;
            matricesAt = frame;
            BEFORE.set(PROJECTION);
            float n = Math.max(NEAR_LEAST, NEAR_PART * FarView.chunks()), f = 2f * reach();
            PROJECTION.set(CapturedRenderingState.INSTANCE.getGbufferProjection()).m22((f + n) / (n - f)).m32(2 * f * n / (n - f));
            PROJECTION.invert(INVERSE);
            if (first) BEFORE.set(PROJECTION);
        }
        return which;
    }

    /** The far land's depth, made with the first question; everywhere 1 (nothing there) until land is drawn. */
    private static int depth() {
        int w = Minecraft.getInstance().gameRenderer.mainRenderTarget().width, h = Minecraft.getInstance().gameRenderer.mainRenderTarget().height;
        if (depthTex != 0 && w == width && h == height) return depthTex;
        width = w;
        height = h;
        target = null;
        int before = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        if (depthTex == 0) depthTex = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, depthTex);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, w, h, 0, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
        plain();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, before);
        int frame = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING), fb = GL30C.glGenFramebuffers();
        boolean mask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), cut = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, fb);
        GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, depthTex, 0);
        GL11C.glDrawBuffer(GL11C.GL_NONE);
        GL11C.glDepthMask(true);
        if (cut) GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1});
        if (cut) GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
        GL11C.glDepthMask(mask);
        GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, frame);
        GL30C.glDeleteFramebuffers(fb);
        return depthTex;
    }

    /** No mip levels, no filter, no repeat, for the texture bound. */
    private static void plain() {
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, 0);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_S, GL12C.GL_CLAMP_TO_EDGE);
        GL11C.glTexParameteri(GL11C.GL_TEXTURE_2D, GL11C.GL_TEXTURE_WRAP_T, GL12C.GL_CLAMP_TO_EDGE);
    }

    // --- drawing -----------------------------------------------------------------------------------------------------

    static void draw(FarRing[] rings, Vec3 eye) {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) return;
        if (pipeline != madeFor) {
            // (what was made for the pack before went with it, except our own program)
            if (program != null) program.free();
            program = null;
            target = null;
            madeFor = pipeline;
            Optional<ProgramSource> source = pipeline.getDHTerrainShader();
            if (source.isEmpty() || !source.get().getVertexSource().orElse("").contains("uFarRing")) {
                FarView.LOG.info("No distant view with {}: it has no program for it", Iris.getCurrentPackName());
                return;
            }
            program = new Program(source.get(), pipeline);
            FarView.LOG.info("The distant view is drawn by {}", Iris.getCurrentPackName());
        }
        if (program == null) return;
        State state = new State();
        try {
            depth();
            if (target == null) {
                target = pipeline.createDHFramebuffer(program.source, false);
                target.addDepthAttachmentBypass(depthTex);
            }
            if (uploaded != rings) upload(rings);
            target.bind();
            GL11C.glViewport(0, 0, width, height);
            GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
            GL11C.glDisable(GL11C.GL_CULL_FACE);
            GL11C.glDisable(GL11C.GL_BLEND);
            GL11C.glDisable(GL11C.GL_POLYGON_OFFSET_FILL);
            GL11C.glEnable(GL11C.GL_DEPTH_TEST);
            GL11C.glDepthFunc(GL11C.GL_LEQUAL);
            GL11C.glDepthMask(true);
            GL11C.glColorMask(true, true, true, true);
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1});
            program.use();
            GL30C.glBindVertexArray(grid);
            boolean half = GL11C.glGetInteger(GL45C.GL_CLIP_DEPTH_MODE) == GL45C.GL_ZERO_TO_ONE;
            float sea = com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge.seaLevelY();
            GL20C.glUniform4f(program.frame, (float) (sea - eye.y), FarRing.CELLS, half ? 0.5f : 1, half ? 0.5f : 0);
            int across = FarRing.CELLS / PATCH;
            for (int i = 0; i < rings.length; i++) {
                FarRing r = rings[i];
                GL20C.glUniform4f(program.ring, (float) (r.x0 - eye.x), (float) (r.z0 - eye.z), r.cell, i * FarRing.CORNERS);
                GL31C.glDrawElementsInstanced(GL11C.GL_TRIANGLES, PATCH * PATCH * 6, GL11C.GL_UNSIGNED_SHORT, 0, across * across);
            }
        } finally {
            ProgramUniforms.clearActiveUniforms();
            ProgramSamplers.clearActiveSamplers();
            state.restore();
        }
    }

    private static void upload(FarRing[] rings) {
        if (grid == 0) {
            grid = GL30C.glGenVertexArrays();
            gridIndices = GL15C.glGenBuffers();
            GL30C.glBindVertexArray(grid);
            GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, gridIndices);
            ShortBuffer b = MemoryUtil.memAllocShort(PATCH * PATCH * 6);
            for (int z = 0; z < PATCH; z++) {
                for (int x = 0; x < PATCH; x++) {
                    int a = z * (PATCH + 1) + x, c = a + PATCH + 1;
                    b.put((short) a).put((short) c).put((short) (a + 1)).put((short) (a + 1)).put((short) c).put((short) (c + 1));
                }
            }
            GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, b.flip(), GL15C.GL_STATIC_DRAW);
            MemoryUtil.memFree(b);
        }
        int before = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), unpack = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (unpack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
        int n = FarRing.CORNERS;
        if (heightTex == 0) heightTex = GL11C.glGenTextures();
        if (colourTex == 0) colourTex = GL11C.glGenTextures();
        FloatBuffer h = MemoryUtil.memAllocFloat(n * n);
        IntBuffer c = MemoryUtil.memAllocInt(n * n);
        try {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, heightTex);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_R32F, n * rings.length, n, 0, GL11C.GL_RED, GL11C.GL_FLOAT, (ByteBuffer) null);
            plain();
            for (int i = 0; i < rings.length; i++) {
                h.clear().put(rings[i].height).flip();
                GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, i * n, 0, n, n, GL11C.GL_RED, GL11C.GL_FLOAT, h);
            }
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, colourTex);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, n * rings.length, n, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            plain();
            for (int i = 0; i < rings.length; i++) {
                c.clear().put(rings[i].colour).flip();
                GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, i * n, 0, n, n, GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, c);
            }
        } finally {
            MemoryUtil.memFree(h);
            MemoryUtil.memFree(c);
        }
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, before);
        if (unpack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, unpack);
        uploaded = rings;
    }

    /** The pack's program for far land, compiled by the mod; its values and textures come from Iris as for any program of the pack. */
    private static final class Program {
        final ProgramSource source;
        final int id, ring, frame;
        private final ProgramUniforms uniforms;
        private final ProgramSamplers samplers;
        private final ProgramImages images;
        private final CustomUniforms custom;

        Program(ProgramSource source, IrisRenderingPipeline pipeline) {
            this.source = source;
            id = GL20C.glCreateProgram();
            int v = shader(GL20C.GL_VERTEX_SHADER, source.getVertexSource().orElseThrow()), f = shader(GL20C.GL_FRAGMENT_SHADER, source.getFragmentSource().orElseThrow());
            GL20C.glAttachShader(id, v);
            GL20C.glAttachShader(id, f);
            GL20C.glLinkProgram(id);
            GL20C.glDeleteShader(v);
            GL20C.glDeleteShader(f);
            if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) throw new IllegalStateException("the far land's program: " + GL20C.glGetProgramInfoLog(id));
            ring = GL20C.glGetUniformLocation(id, "uFarRing");
            frame = GL20C.glGetUniformLocation(id, "uFarFrame");

            int before = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
            GL20C.glUseProgram(id);
            ProgramUniforms.Builder u = ProgramUniforms.builder("terrain_diffusion_far", id);
            ProgramSamplers.Builder s = ProgramSamplers.builder(id, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
            ProgramImages.Builder i = ProgramImages.builder(id);
            custom = pipeline.getCustomUniforms();
            CommonUniforms.addDynamicUniforms(u, FogMode.PER_VERTEX);
            custom.assignTo(u);
            pipeline.addGbufferOrShadowSamplers(s, i, pipeline::getFlippedAfterPrepare, false, false, false, false);
            custom.mapholderToPass(u, this);
            uniforms = u.buildUniforms();
            samplers = s.build();
            images = i.build();
            GL20C.glUseProgram(before);
        }

        /** Iris' text is for its own translator, by the first line; nothing else in it is not good for every driver. */
        private static int shader(int kind, String text) {
            int s = GL20C.glCreateShader(kind);
            GL20C.glShaderSource(s, text.replaceFirst("(?m)^\\s*#version\\s+\\d+(\\s+\\w+)?", "#version 410 core"));
            GL20C.glCompileShader(s);
            if (GL20C.glGetShaderi(s, GL20C.GL_COMPILE_STATUS) == 0) {
                throw new IllegalStateException("the far land's " + (kind == GL20C.GL_VERTEX_SHADER ? "vertex" : "fragment") + " program: " + GL20C.glGetShaderInfoLog(s));
            }
            return s;
        }

        void use() {
            GL20C.glUseProgram(id);
            samplers.update();
            uniforms.update();
            custom.push(this);
            images.update();
        }

        void free() {
            GL20C.glDeleteProgram(id);
        }
    }

    /** What the drawing changes of the driver's state, as it was. */
    private static final class State {
        private final int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), array = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
        private final int draw = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING), read = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING);
        private final int unit = GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE), func = GL11C.glGetInteger(GL11C.GL_DEPTH_FUNC);
        private final int[] view = new int[4], colours = new int[4];
        private final boolean depth = GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), mask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK);
        private final boolean cull = GL11C.glIsEnabled(GL11C.GL_CULL_FACE), cut = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        private final boolean offset = GL11C.glIsEnabled(GL11C.GL_POLYGON_OFFSET_FILL);
        private final boolean[] blend = new boolean[8];

        State() {
            GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, view);
            GL11C.glGetIntegerv(GL11C.GL_COLOR_WRITEMASK, colours);
            for (int i = 0; i < blend.length; i++) blend[i] = GL30C.glIsEnabledi(GL11C.GL_BLEND, i);
        }

        void restore() {
            GL20C.glUseProgram(program);
            GL30C.glBindVertexArray(array);
            GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, draw);
            GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, read);
            GL13C.glActiveTexture(unit);
            GL11C.glDepthFunc(func);
            GL11C.glDepthMask(mask);
            GL11C.glColorMask(colours[0] != 0, colours[1] != 0, colours[2] != 0, colours[3] != 0);
            GL11C.glViewport(view[0], view[1], view[2], view[3]);
            set(GL11C.GL_DEPTH_TEST, depth);
            set(GL11C.GL_CULL_FACE, cull);
            set(GL11C.GL_SCISSOR_TEST, cut);
            set(GL11C.GL_POLYGON_OFFSET_FILL, offset);
            for (int i = 0; i < blend.length; i++) {
                if (blend[i]) GL30C.glEnablei(GL11C.GL_BLEND, i);
                else GL30C.glDisablei(GL11C.GL_BLEND, i);
            }
        }

        private static void set(int what, boolean on) {
            if (on) GL11C.glEnable(what);
            else GL11C.glDisable(what);
        }
    }
}
