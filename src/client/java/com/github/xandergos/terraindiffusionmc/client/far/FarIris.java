package com.github.xandergos.terraindiffusionmc.client.far;

import com.github.xandergos.terraindiffusionmc.client.ClientSettings;
import com.github.xandergos.terraindiffusionmc.client.curve.WorldCurvature;
import com.mojang.blaze3d.opengl.GlStateManager;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.compat.dh.DHCompat;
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
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector2f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Draws the distant land with Iris and a patched Photon. The pack brings the program ({@code td_photon_far_*.glsl}, in the
 * file every pack may have for far land), Iris gives its finished text, the pack's values and the buffer the ground's surface
 * goes into; the mod compiles it, draws a grid with it before the game's own ground, and keeps the depth in a texture of its
 * own: Iris hands the packs the game's depth turned around, too coarse beyond a few kilometres. The sea comes later in the
 * frame, once the pack has lit the ground, and lakes and wide rivers with it: a sheet marked as water, which the pack turns into
 * its own distant water.
 * Touched only with Iris.
 */
public final class FarIris {
    /** The near plane stands this part of the drawn chunks' distance away, and at least so far (blocks). */
    private static final float NEAR_PART = 0.4f, NEAR_LEAST = 8;
    /** The land begins to show this far before the chunks' edge, and does so fully this far before it (blocks). */
    private static final float JOIN_FROM = 28, JOIN_TO = 12;

    /** What was made for the pack in use, and for which. */
    private static IrisRenderingPipeline madeFor;
    private static Program program, seaProgram;
    /** The land as blocks: made when it is wanted for the first time; {@link #noBlocks}: it could not be, the pack's land stays smooth. */
    private static Program blocksProgram, seaBlocksProgram;
    private static boolean noBlocks;
    private static GlFramebuffer target, seaTarget;
    /** The two depth textures, to copy from one to the other. */
    private static int copyFrom, copyTo;
    /** Patches in the list: the ground's come first, then the sea's, which waits for its turn in the frame. */
    private static int groundPatches, seaPatches;
    /** The pieces of blocks, in a list of their own; its room, enough for all that are on the card. */
    private static int blockGrid, blockList, blockPatches, topTex, lookTex;
    private static IntBuffer blockPlaces;
    private static final int MOST_BLOCKS = 4 * FarBlocks.ACROSS * FarBlocks.DOWN;
    /** Whether the ground of this picture is drawn as blocks: the sea goes with it. */
    private static boolean asBlocks;
    /** When they were wanted last; so long (nanoseconds) what is known of them is kept for a change of mind. */
    private static long wantedAt;
    private static final long KEPT = 60_000_000_000L;
    private static boolean seaDue;
    private static int width, height;
    private static int depthTex, solidTex, heightTex, colourTex, grid, patches;
    /** What is drawn of the textures, ring by ring, and in which of its two places each ring lies. */
    private static final FarRing[] held = new FarRing[FarLand.RINGS];
    private static final int[] place = new int[FarLand.RINGS];
    /** The rings on their way into the textures (null: none), and the one whose turn it is. */
    private static FarRing[] coming;
    private static int arriving;
    private static final float[] at = new float[4 * FarLand.RINGS], GRID = new float[3];
    private static final IntBuffer list = MemoryUtil.memAllocInt(2 * 3 * FarLand.RINGS * FarRing.PATCHES * FarRing.PATCHES);
    private static final IntBuffer SEA_LIST = MemoryUtil.memAllocInt(3 * FarLand.RINGS * FarRing.PATCHES * FarRing.PATCHES);
    private static final FrustumIntersection view = new FrustumIntersection();
    private static final FarBlocks BLOCKS = new FarBlocks(view);
    /** How many points of the picture a length of 1 seen from a distance of 1 has, as the blocks' sizes take it. */
    private static double focal;
    /** It follows the picture's own only when that is off by more than this part: running widens the view a little, a spyglass narrows it. */
    private static final double STEADY = 0.2;
    /** Where ground is missing, by direction, as the programs take it, and how far the eye sees over the sea (blocks). */
    private static final Matrix4f[] GAPS = {new Matrix4f().zero(), new Matrix4f().zero(), new Matrix4f().zero(), new Matrix4f().zero()};
    private static FarGap gap = new FarGap();
    private static long gapAt;
    private static float horizon;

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
                .uniform2f(f, "uFarJoin", FarIris::join)
                .uniform1f(f, "uFarHorizon", () -> horizon);
        for (int k = 0; k < GAPS.length; k++) {
            Matrix4f of = GAPS[k];
            uniforms.uniformMatrix(f, "uFarGap" + k, () -> of);
        }
    }

    public static void samplers(SamplerHolder samplers) {
        if (samplers.hasSampler("uFarDepthTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, FarIris::depth, () -> GlSampler.NEAREST, "uFarDepthTex");
        if (samplers.hasSampler("uFarSolidTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> depth() == 0 ? 0 : solidTex, () -> GlSampler.NEAREST, "uFarSolidTex");
        if (samplers.hasSampler("uFarHeightTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> heightTex, () -> GlSampler.NEAREST, "uFarHeightTex");
        if (samplers.hasSampler("uFarColourTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> colourTex, () -> GlSampler.NEAREST, "uFarColourTex");
        if (samplers.hasSampler("uFarTopTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> topTex, () -> GlSampler.NEAREST, "uFarTopTex");
        if (samplers.hasSampler("uFarLookTex")) samplers.addDynamicSampler(TextureType.TEXTURE_2D, () -> lookTex, () -> GlSampler.NEAREST, "uFarLookTex");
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
        target = seaTarget = null;
        int before = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), draw = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
        if (depthTex == 0) {
            depthTex = GL11C.glGenTextures();
            solidTex = GL11C.glGenTextures();
            copyFrom = GL30C.glGenFramebuffers();
            copyTo = GL30C.glGenFramebuffers();
        }
        boolean mask = GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), cut = GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST);
        GL11C.glDepthMask(true);
        if (cut) GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        for (int i = 0; i < 2; i++) {
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, i == 0 ? depthTex : solidTex);
            GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_DEPTH_COMPONENT32F, w, h, 0, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, (ByteBuffer) null);
            plain();
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, i == 0 ? copyFrom : copyTo);
            GL30C.glFramebufferTexture2D(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL11C.GL_TEXTURE_2D, i == 0 ? depthTex : solidTex, 0);
            GL11C.glDrawBuffer(GL11C.GL_NONE);
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1});
        }
        if (cut) GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
        GL11C.glDepthMask(mask);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, before);
        GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, draw);
        filled = false;
        return depthTex;
    }

    /** Whether the depth textures hold land of the last picture. */
    private static boolean filled;

    /** Has the pack in use loaded again, with the distant view or without it; nothing without a pack. */
    static void reload() {
        // (Iris loads the pack by itself when Distant Horizons has begun or ceased to draw, as soon as it is asked: not twice)
        if (Iris.getCurrentPack().isPresent()) DHCompat.hasRenderingEnabled();
        if (!FarView.told() || Iris.getCurrentPack().isEmpty()) return;
        try {
            Iris.reload();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** No land in this picture (another dimension, a world that has just begun): what the last one left must go. */
    static void none() {
        seaDue = false;
        for (Matrix4f g : GAPS) g.zero();
        gap = new FarGap();
        BLOCKS.forget();
        if (!filled) return;
        width = 0;   // (made anew, and so empty, with the next question)
        depth();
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

    /** The ground, before the game's own. */
    static void draw(FarRing[] rings, Vec3 eye) {
        seaDue = false;
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) return;
        if (pipeline != madeFor) open(pipeline);
        if (program == null) return;
        State state = new State();
        try {
            depth();
            hold(rings);
            boolean want = ClientSettings.farBlocks() && blocks(pipeline);
            if (want) wantedAt = System.nanoTime();
            else if (System.nanoTime() - wantedAt > KEPT) BLOCKS.forget();
            boolean blocks = asBlocks = list(eye, want);
            // (new land comes as blocks some pictures later: until then the haze is that of the land they show)
            gaps(eye, blocks ? BLOCKS.drawn() : held);
            if (target == null) {
                target = pipeline.createDHFramebuffer(program.source, false);
                target.addDepthAttachmentBypass(depthTex);
            }
            target.bind();
            prepare(blocks ? blocksProgram : program, eye);
            GL30C.glClearBufferfv(GL11C.GL_DEPTH, 0, new float[]{1});
            int first = blocks ? 8 : 3;
            boolean tell = (told & first) == 0;
            if (tell) (blocks ? blocksProgram : program).tell(blocks ? "the values for the blocks" : "2 of 3, the values");
            if (blocks) blocks(eye);
            else patches(0, groundPatches);
            if (tell) tellTarget(blocks ? "the blocks' colour target" : "3 of 3, the colour target", blocks ? blockPatches : groundPatches);
            // (kept as it is without the sea)
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, copyFrom);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, copyTo);
            GL30C.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11C.GL_DEPTH_BUFFER_BIT, GL11C.GL_NEAREST);
            told |= first;
            filled = true;
            seaDue = seaPatches > 0;
        } finally {
            close(state);
        }
    }

    /** The sea, over the ground the pack has lit by then; asked at each of the moments that may be the first one after that. */
    static void drawSea(Vec3 eye) {
        if (!seaDue || !(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline) || pipeline != madeFor
                || seaProgram == null || pipeline.isBeforeTranslucent) return;
        seaDue = false;
        State state = new State();
        try {
            depth();
            if (seaTarget == null) {
                seaTarget = pipeline.createDHFramebuffer(seaProgram.source, true);
                seaTarget.addDepthAttachmentBypass(depthTex);
            }
            seaTarget.bind();
            Program p = asBlocks && seaBlocksProgram != null ? seaBlocksProgram : seaProgram;
            prepare(p, eye);
            boolean tell = (told & 4) == 0;
            if (tell) p.tell("the values for the sea");
            patches(groundPatches, seaPatches);
            if (tell) tellTarget("the sea's colour target", seaPatches);
            told |= 4;
        } finally {
            close(state);
        }
    }

    /** What the pack in use brings for the mod; what was made for the one before went with it, except the mod's own programs. */
    private static void open(IrisRenderingPipeline pipeline) {
        if (program != null) program.free();
        if (seaProgram != null) seaProgram.free();
        if (blocksProgram != null) blocksProgram.free();
        if (seaBlocksProgram != null) seaBlocksProgram.free();
        program = seaProgram = blocksProgram = seaBlocksProgram = null;
        noBlocks = false;
        target = seaTarget = null;
        madeFor = pipeline;
        told = 0;
        program = make(pipeline, pipeline.getDHTerrainShader(), "1 of 3, the text");
        if (program == null) return;
        seaProgram = make(pipeline, pipeline.getDHWaterShader(), "the sea's text");
        FarView.LOG.info("The distant view is drawn by {}", Iris.getCurrentPackName());
    }

    /** Whether the pack in use can draw the land as blocks: the same texts, with the other look put in. */
    private static boolean blocks(IrisRenderingPipeline pipeline) {
        if (blocksProgram != null || noBlocks) return !noBlocks;
        blocksProgram = asBlocks(program, pipeline);
        noBlocks = blocksProgram == null;
        if (noBlocks) FarView.LOG.warn("The distant land stays smooth: {} knows no blocks", Iris.getCurrentPackName());
        else if (seaProgram != null) seaBlocksProgram = asBlocks(seaProgram, pipeline);
        return !noBlocks;
    }

    private static Program asBlocks(Program of, IrisRenderingPipeline pipeline) {
        String vertex = blocks(of.source.getVertexSource().orElseThrow()), fragment = blocks(of.source.getFragmentSource().orElseThrow());
        return vertex == null || fragment == null ? null : new Program(of.source, vertex, fragment, pipeline);
    }

    private static final Pattern SWITCH = Pattern.compile("const\\s+int\\s+TD_FAR_LOOK\\s*=\\s*0");

    /** The text with the blocks' look in it; null if it has no place for it. */
    static String blocks(String text) {
        Matcher m = SWITCH.matcher(text);
        return m.find() ? text.substring(0, m.end() - 1) + '1' + text.substring(m.end()) : null;
    }

    private static Program make(IrisRenderingPipeline pipeline, Optional<ProgramSource> source, String what) {
        String vertex = source.flatMap(ProgramSource::getVertexSource).orElse(""), fragment = source.flatMap(ProgramSource::getFragmentSource).orElse("");
        boolean ours = vertex.contains("td_far_patch") && fragment.contains("td_far_surface");
        FarView.LOG.info("Iris hands over {}: {}; vertex {} characters, fragment {}", what, source.isEmpty() ? "NONE" : ours ? "ours" : "NOT OURS",
                vertex.length(), fragment.length());
        return ours ? new Program(source.get(), vertex, fragment, pipeline) : null;
    }

    /** The driver's state for either pass, and what the program needs besides what Iris gives it. */
    private static void prepare(Program p, Vec3 eye) {
        GL11C.glViewport(0, 0, width, height);
        GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
        GL11C.glDisable(GL11C.GL_CULL_FACE);
        GL11C.glDisable(GL11C.GL_BLEND);
        GL11C.glDisable(GL11C.GL_POLYGON_OFFSET_FILL);
        GL11C.glEnable(GL11C.GL_DEPTH_TEST);
        GL11C.glDepthFunc(GL11C.GL_LEQUAL);
        GL11C.glDepthMask(true);
        GL11C.glColorMask(true, true, true, true);
        p.use();
        boolean half = GL11C.glGetInteger(GL45C.GL_CLIP_DEPTH_MODE) == GL45C.GL_ZERO_TO_ONE;
        float sea = com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge.seaLevelY();
        GL20C.glUniform4f(p.frame, (float) (sea - eye.y), FarRing.CELLS, half ? 0.5f : 1, half ? 0.5f : 0);
        GL20C.glUniform1f(p.curve, (float) (metres() / WorldCurvature.TWICE_RADIUS));
        GL20C.glUniform4fv(p.ring, at);
        GL20C.glUniform3fv(p.cells, GRID);
        int water = FarView.waterColour();
        GL20C.glUniform3f(p.sea, (water >> 16 & 255) / 255f, (water >> 8 & 255) / 255f, (water & 255) / 255f);
        GL30C.glBindVertexArray(grid);
    }

    private static void patches(int from, int count) {
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, patches);
        GL30C.glVertexAttribIPointer(0, 3, GL11C.GL_INT, 0, 12L * from);
        GL31C.glDrawElementsInstanced(GL11C.GL_TRIANGLES, FarRing.PATCH * FarRing.PATCH * 6, GL11C.GL_UNSIGNED_SHORT, 0, count);
    }

    /** The list of blocks' pieces made for this picture. */
    private static void blocks(Vec3 eye) {
        int x = (int) Math.floor(eye.x), z = (int) Math.floor(eye.z);
        GL20C.glUniform2i(blocksProgram.over, x, z);
        GL20C.glUniform2f(blocksProgram.in, (float) (eye.x - x), (float) (eye.z - z));
        GL20C.glUniform2f(blocksProgram.two, (float) two(), (float) FarBlocks.beside(FarView.chunks()));
        GL30C.glBindVertexArray(blockGrid);
        // (sides that look away are left out; the game never changes which way round is the front)
        GL11C.glEnable(GL11C.GL_CULL_FACE);
        GL31C.glDrawElementsInstanced(GL11C.GL_TRIANGLES, FarBlocks.INDICES, GL11C.GL_UNSIGNED_SHORT, 0, blockPatches);
        GL11C.glDisable(GL11C.GL_CULL_FACE);
    }

    private static double two() {
        return FarBlocks.two(height, focal);
    }

    private static void close(State state) {
        ProgramUniforms.clearActiveUniforms();
        ProgramSamplers.clearActiveSamplers();
        state.restore();
    }

    /** What the log says already of what Iris handed over for the pack in use: 3 the ground's, 4 the sea's, 8 the blocks'. */
    private static int told;

    /** The buffer the ground goes into, right after the first drawing: whether it is one. */
    private static void tellTarget(String what, int count) {
        int state = GL30C.glCheckFramebufferStatus(GL30C.GL_DRAW_FRAMEBUFFER), first = GL11C.glGetInteger(GL20C.GL_DRAW_BUFFER0), second = GL11C.glGetInteger(GL20C.GL_DRAW_BUFFER0 + 1);
        boolean colour = first != GL11C.GL_NONE;
        int tex = colour ? GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER, first, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) : 0;
        int depth = GL30C.glGetFramebufferAttachmentParameteri(GL30C.GL_DRAW_FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        boolean fine = state == GL30C.GL_FRAMEBUFFER_COMPLETE && tex != 0 && second == GL11C.GL_NONE && depth == depthTex;
        FarView.LOG.info("Iris hands over {}: {}; state 0x{}, buffer 0x{} is texture {}, a second one {}, depth texture {} (ours {}), {} x {}",
                what, fine ? "fine" : "WRONG", Integer.toHexString(state), Integer.toHexString(first), tex, second != GL11C.GL_NONE, depth, depthTex, width, height);
        if (LOOK) lookAtTarget(colour, first, count);
    }

    /** Whether the first drawing is read back for the log. For tests only: it makes the graphics card wait. */
    private static final boolean LOOK = Boolean.getBoolean("td.far.look");

    /** What says how the picture is laid out in memory when it is read back. */
    private static final int[] PACK = {GL11C.GL_PACK_ROW_LENGTH, GL11C.GL_PACK_SKIP_ROWS, GL11C.GL_PACK_SKIP_PIXELS, GL11C.GL_PACK_ALIGNMENT};

    /** How much of the picture is land, and one point of what was written there. */
    private static void lookAtTarget(boolean colour, int first, int count) {
        // (the game leaves the width of its last screenshot in the row length: read with that, a smaller picture runs over the buffer's end)
        int[] was = new int[PACK.length];
        for (int i = 0; i < PACK.length; i++) {
            was[i] = GL11C.glGetInteger(PACK[i]);
            GL11C.glPixelStorei(PACK[i], PACK[i] == GL11C.GL_PACK_ALIGNMENT ? 4 : 0);
        }
        FloatBuffer z = MemoryUtil.memAllocFloat(width * height), p = MemoryUtil.memCallocFloat(4);
        int read = GL11C.glGetInteger(GL30C.GL_READ_FRAMEBUFFER_BINDING), land = 0, at = -1;
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING));
        int pack = GL11C.glGetInteger(GL21C.GL_PIXEL_PACK_BUFFER_BINDING);
        if (pack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, 0);
        GL11C.glReadPixels(0, 0, width, height, GL11C.GL_DEPTH_COMPONENT, GL11C.GL_FLOAT, z);
        for (int i = 0; i < width * height; i++) {
            if (z.get(i) >= 1) continue;
            land++;
            at = i;
        }
        if (colour && at >= 0) {
            GL11C.glReadBuffer(first);
            GL11C.glReadPixels(at % width, at / width, 1, 1, GL11C.GL_RGBA, GL11C.GL_FLOAT, p);
        }
        if (pack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_PACK_BUFFER, pack);
        GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, read);
        for (int i = 0; i < PACK.length; i++) GL11C.glPixelStorei(PACK[i], was[i]);
        FarView.LOG.info("The first drawing: {} patches, {} % of the picture has land or sea now, a point of it is {} {} {} {}; OpenGL's error {}", count,
                Math.round(1000f * land / (width * height)) / 10f, p.get(0), p.get(1), p.get(2), p.get(3), GL11C.glGetError());
        MemoryUtil.memFree(z);
        MemoryUtil.memFree(p);
    }

    /** Height of the sea and metres of a block, as every other part of the picture takes them. */
    private static double metres() {
        return com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge.metresPerBlock();
    }

    /** Looks where the ground that is drawn now has gaps; the pack's own programs hear of it with their next picture. */
    private static void gaps(Vec3 eye, FarRing[] held) {
        long now = System.nanoTime();
        double over = eye.y - com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge.seaLevelY();
        float[] g = gap.look(held, eye.x, over, eye.z, Math.min(1, (now - gapAt) / 1e9));
        gapAt = now;
        for (int k = 0; k < GAPS.length; k++) GAPS[k].set(g, 16 * k);
        horizon = (float) Math.sqrt(Math.max(1, over) * WorldCurvature.TWICE_RADIUS / metres());
    }

    /**
     * The patches that may be in the picture, into the buffer they are drawn from, and the rings' places from the eye.
     * Left out: what a ring further in covers, what lies wholly under the game's own chunks, what is beside
     * or behind the view. As blocks: the ground's patches in the blocks' own list, the sea's here as always.
     *
     * @return whether the ground is there as blocks; right after they have been chosen it is not yet
     */
    private static boolean list(Vec3 eye, boolean blocks) {
        list.clear();
        SEA_LIST.clear();
        FarRing.places(held, eye.x, eye.z, at, GRID);
        float sea = com.github.xandergos.terraindiffusionmc.client.shader.WeatherShaderBridge.seaLevelY();
        double near = join().x, curve = metres() / WorldCurvature.TWICE_RADIUS;
        view.set(new Matrix4f(matrices(PROJECTION)).mul(CapturedRenderingState.INSTANCE.getGbufferModelView()));
        if (blocks) blocks = listBlocks(eye, sea, near, curve);
        for (int k = 0; k < held.length; k++) {
            FarRing r = held[k];
            if (r == null) continue;
            double x0 = r.x0() - eye.x, z0 = r.z0() - eye.z, w = r.cell * FarRing.PATCH;
            at[4 * k + 3] = (2 * k + place[k]) * FarRing.CORNERS;
            for (int a = 0; a < FarRing.PATCHES; a++) {
                for (int b = 0; b < FarRing.PATCHES; b++) {
                    if (!r.whole[a * FarRing.PATCHES + b] || r.covered(k == 0 ? null : held[k - 1], a, b)) continue;
                    double x = x0 + b * w, z = z0 + a * w;
                    double fx = Math.max(Math.abs(x), Math.abs(x + w)), fz = Math.max(Math.abs(z), Math.abs(z + w)), far2 = fx * fx + fz * fz;
                    if (far2 < near * near) continue;
                    // (the drop at the far corner; "Stronger" lowers it further, by no more than the ground's own height of the drawn world)
                    double drop = Math.max(curve * far2, WorldCurvature.drop(far2)), y = sea - eye.y;
                    if (!view.testAab((float) x, (float) (y + r.low[a * FarRing.PATCHES + b] - drop), (float) z,
                            (float) (x + w), (float) (y + Math.max(0, r.high[a * FarRing.PATCHES + b])), (float) (z + w))) continue;
                    if (!blocks) list.put(b).put(a).put(k);
                    if (r.wet[a * FarRing.PATCHES + b]) SEA_LIST.put(b).put(a).put(k);
                }
            }
        }
        groundPatches = list.position() / 3;
        seaPatches = SEA_LIST.position() / 3;
        list.put(SEA_LIST.flip());
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, patches);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, list.flip(), GL15C.GL_STREAM_DRAW);
        return blocks;
    }

    /** The same for the ground as blocks; false while none of them are ready. */
    private static boolean listBlocks(Vec3 eye, float sea, double near, double curve) {
        double now = height / 2.0 * matrices(PROJECTION).m11();
        if (!(Math.abs(focal / now - 1) <= STEADY)) focal = now;
        if (blockGrid == 0) makeBlocks();
        int before = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), unpack = plainUnpack();
        blockPlaces.clear();
        blockPatches = BLOCKS.list(held, eye.x, eye.y - sea, eye.z, two(), FarBlocks.beside(FarView.chunks()), near, far2 -> Math.max(curve * far2, WorldCurvature.drop(far2)),
                blockPlaces, FarIris::put);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, before);
        if (unpack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, unpack);
        if (blockPatches < 0) return false;
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, blockList);
        GL15C.glBufferData(GL15C.GL_ARRAY_BUFFER, blockPlaces.flip(), GL15C.GL_STREAM_DRAW);
        return true;
    }

    /** What a patch of blocks looks like, to its place in the textures. */
    private static void put(int room, ShortBuffer tops, IntBuffer looks) {
        int n = FarTops.ROW, x = room % FarBlocks.ACROSS * n, y = room / FarBlocks.ACROSS * n;
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, topTex);
        GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, x, y, n, n, GL30C.GL_RGBA_INTEGER, GL11C.GL_SHORT, tops);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, lookTex);
        GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, x, y, n, n, GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, looks);
    }

    /** What is given to the textures comes from memory, one row after the other; the buffer it would have come from before. */
    private static int plainUnpack() {
        int unpack = GL11C.glGetInteger(GL21C.GL_PIXEL_UNPACK_BUFFER_BINDING);
        if (unpack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ROW_LENGTH, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_ROWS, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_SKIP_PIXELS, 0);
        GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 4);
        return unpack;
    }

    /** The grid of one piece of blocks, the buffer for their list, the two textures for what they look like. */
    private static void makeBlocks() {
        blockPlaces = MemoryUtil.memAllocInt(FarBlocks.NUMBERS * MOST_BLOCKS);
        int before = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
        blockGrid = GL30C.glGenVertexArrays();
        GL30C.glBindVertexArray(blockGrid);
        GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, GL15C.glGenBuffers());
        ShortBuffer b = MemoryUtil.memAllocShort(FarBlocks.INDICES);
        FarBlocks.indices(b);
        GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, b.flip(), GL15C.GL_STATIC_DRAW);
        MemoryUtil.memFree(b);
        blockList = GL15C.glGenBuffers();
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, blockList);
        GL20C.glEnableVertexAttribArray(1);
        GL30C.glVertexAttribIPointer(1, FarBlocks.NUMBERS, GL11C.GL_INT, 0, 0);
        GL33C.glVertexAttribDivisor(1, 1);
        GL30C.glBindVertexArray(before);

        int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), wide = FarBlocks.ACROSS * FarTops.ROW, high = FarBlocks.DOWN * FarTops.ROW;
        topTex = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, topTex);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RGBA16I, wide, high, 0, GL30C.GL_RGBA_INTEGER, GL11C.GL_SHORT, (ByteBuffer) null);
        plain();
        lookTex = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, lookTex);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, wide, high, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        plain();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, bound);
    }

    /**
     * Takes one changed ring into the textures (more would hold up the picture); all of them when there are none yet. They
     * fit together only as they were made, so they are drawn once all are there: a changed one goes beside the one still drawn.
     */
    private static void hold(FarRing[] rings) {
        if (grid == 0) make();
        if (coming == null) {
            if (Arrays.equals(rings, held)) return;
            coming = rings;
            arriving = held.length;
        }
        int before = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), unpack = plainUnpack();
        int n = FarRing.CORNERS;
        while (--arriving >= 0) {
            int k = arriving, column = (2 * k + 1 - place[k]) * n;
            FarRing r = k < coming.length ? coming[k] : null;
            if (r == null || r == held[k]) continue;
            FloatBuffer h = MemoryUtil.memAllocFloat(2 * n * n);
            IntBuffer c = MemoryUtil.memAllocInt(n * n);
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, heightTex);
            for (int i = 0; i < n * n; i++) h.put(r.lit(i)).put(r.water[i]);
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, column, 0, n, n, GL30C.GL_RG, GL11C.GL_FLOAT, h.flip());
            GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, colourTex);
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, column, 0, n, n, GL12C.GL_BGRA, GL12C.GL_UNSIGNED_INT_8_8_8_8_REV, c.put(r.colour).flip());
            MemoryUtil.memFree(h);
            MemoryUtil.memFree(c);
            if (held[k] != null) break;
        }
        if (arriving <= 0) {
            for (int k = 0; k < held.length; k++) {
                FarRing r = k < coming.length ? coming[k] : null;
                if (r != null && r != held[k]) place[k] = 1 - place[k];
                held[k] = r;
            }
            coming = null;
        }
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, before);
        if (unpack != 0) GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, unpack);
    }

    /** The grid of one patch, the buffer for the list of patches, the two textures. */
    private static void make() {
        int p = FarRing.PATCH, n = FarRing.CORNERS, before = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        grid = GL30C.glGenVertexArrays();
        GL30C.glBindVertexArray(grid);
        GL15C.glBindBuffer(GL15C.GL_ELEMENT_ARRAY_BUFFER, GL15C.glGenBuffers());
        ShortBuffer b = MemoryUtil.memAllocShort(p * p * 6);
        for (int z = 0; z < p; z++) {
            for (int x = 0; x < p; x++) {
                int a = z * (p + 1) + x, c = a + p + 1;
                b.put((short) a).put((short) c).put((short) (a + 1)).put((short) (a + 1)).put((short) c).put((short) (c + 1));
            }
        }
        GL15C.glBufferData(GL15C.GL_ELEMENT_ARRAY_BUFFER, b.flip(), GL15C.GL_STATIC_DRAW);
        MemoryUtil.memFree(b);
        patches = GL15C.glGenBuffers();
        GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, patches);
        GL20C.glEnableVertexAttribArray(0);
        GL30C.glVertexAttribIPointer(0, 3, GL11C.GL_INT, 0, 0);
        GL33C.glVertexAttribDivisor(0, 1);
        heightTex = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, heightTex);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL30C.GL_RG32F, 2 * n * held.length, n, 0, GL30C.GL_RG, GL11C.GL_FLOAT, (ByteBuffer) null);
        plain();
        colourTex = GL11C.glGenTextures();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, colourTex);
        GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA8, 2 * n * held.length, n, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        plain();
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, before);
    }

    /** The pack's program for far land, compiled by the mod; its values and textures come from Iris as for any program of the pack. */
    private static final class Program {
        final ProgramSource source;
        final int id, ring, cells, frame, curve, sea, over, in, two;
        private final ProgramUniforms uniforms;
        private final ProgramSamplers samplers;
        private final ProgramImages images;
        private final CustomUniforms custom;

        Program(ProgramSource source, String vertex, String fragment, IrisRenderingPipeline pipeline) {
            this.source = source;
            id = GL20C.glCreateProgram();
            int v = shader(GL20C.GL_VERTEX_SHADER, vertex), f = shader(GL20C.GL_FRAGMENT_SHADER, fragment);
            GL20C.glAttachShader(id, v);
            GL20C.glAttachShader(id, f);
            GL20C.glLinkProgram(id);
            GL20C.glDeleteShader(v);
            GL20C.glDeleteShader(f);
            if (GL20C.glGetProgrami(id, GL20C.GL_LINK_STATUS) == 0) throw new IllegalStateException("the far land's program: " + GL20C.glGetProgramInfoLog(id));
            ring = GL20C.glGetUniformLocation(id, "uFarRing");
            cells = GL20C.glGetUniformLocation(id, "uFarGrid");
            frame = GL20C.glGetUniformLocation(id, "uFarFrame");
            curve = GL20C.glGetUniformLocation(id, "uFarCurve");
            sea = GL20C.glGetUniformLocation(id, "uFarSea");
            over = GL20C.glGetUniformLocation(id, "uFarOver");
            in = GL20C.glGetUniformLocation(id, "uFarIn");
            two = GL20C.glGetUniformLocation(id, "uFarTwo");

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

        /** Into the log: every value and texture the program reads, as it stands now that Iris has set them. */
        void tell(String what) {
            StringBuilder s = new StringBuilder();
            int missing = 0;
            int[] units = new int[1];
            float[] v = new float[16];
            for (String name : new String[]{"gbufferModelView", "uFarProjection", "view_pixel_size", "taa_offset", "frameCounter", "uFarJoin", "uWorldCurve",
                    "uFarHeightTex", "uFarColourTex", "uFarTopTex", "uFarLookTex"}) {
                int at = GL20C.glGetUniformLocation(id, name);
                s.append("; ").append(name).append(' ');
                if (at < 0) {
                    s.append("not used");
                } else if (name.endsWith("Tex")) {
                    GL20C.glGetUniformiv(id, at, units);
                    GlStateManager._activeTexture(GL13C.GL_TEXTURE0 + units[0]);
                    int bound = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D), want = switch (name) {
                        case "uFarHeightTex" -> heightTex;
                        case "uFarColourTex" -> colourTex;
                        case "uFarTopTex" -> topTex;
                        default -> lookTex;
                    };
                    s.append("unit ").append(units[0]).append(bound == want ? " ours" : " NOT OURS");
                    if (bound != want) missing++;
                } else {
                    int type = GL31C.glGetActiveUniformsi(id, GL31C.glGetUniformIndices(id, name), GL31C.GL_UNIFORM_TYPE);
                    if (type == GL11C.GL_INT) {
                        GL20C.glGetUniformiv(id, at, units);
                        s.append(units[0]);
                        continue;
                    }
                    GL20C.glGetUniformfv(id, at, v);
                    int n = type == GL20C.GL_FLOAT_MAT4 ? 16 : 2;
                    float sum = 0;
                    for (int i = 0; i < n; i++) sum += Math.abs(v[i]);
                    // (these two are 0 in many pictures: without the curve, in the frame without a shift)
                    if (sum == 0 && !name.equals("uWorldCurve") && !name.equals("taa_offset")) {
                        s.append("NOT SET");
                        missing++;
                    } else {
                        s.append(n == 16 ? "set, " + v[0] + " " + v[5] + " " + v[10] + " " + v[14] : v[0] + " " + v[1]);
                    }
                }
            }
            FarView.LOG.info("Iris hands over {}: {}{}", what, missing == 0 ? "all there" : missing + " MISSING", s);
        }

        void free() {
            GL20C.glDeleteProgram(id);
        }
    }

    /**
     * What the drawing changes of the driver's state, as it was. The game remembers which frame buffers and which texture unit
     * it chose last and leaves out what it thinks is so already: those two are only ever changed through the game.
     */
    private static final class State {
        private final int program = GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM), array = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING), buffer = GL11C.glGetInteger(GL15C.GL_ARRAY_BUFFER_BINDING);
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
            GL15C.glBindBuffer(GL15C.GL_ARRAY_BUFFER, buffer);
            GlStateManager._glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, draw);
            GlStateManager._glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, read);
            GlStateManager._activeTexture(unit);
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
