package com.github.xandergos.terraindiffusionmc.client.surf;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import org.lwjgl.opengl.GL20C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Set;

/** The surf under Iris: its mesh runs in a pack's water program. Touched only when Iris is installed. */
final class SurfIris {
    private static final Logger LOG = LoggerFactory.getLogger("terrain-diffusion-mc/surf");
    /** What the patched program must read of the mesh ({@link SurfVertices}) besides the place, by the names it binds them under. */
    private static final Set<String> READS = Set.of("at_tangent", "mc_midTexCoord", "at_midBlock");

    /** The pack whose programs asked for the surf's data. */
    private static String knows;
    /** Whether the pack's water program has been looked at since the pack was loaded; whether it cannot tell the surf's mesh from a block. */
    private static boolean checked, blind;
    /** Draws looked at that did not run in the pack's water program. */
    private static int elsewhere;

    private SurfIris() {
    }

    static VertexFormat format() {
        return IrisVertexFormats.TERRAIN;
    }

    static void assign(RenderPipeline pipeline) {
        IrisApi.getInstance().assignPipeline(pipeline, IrisProgram.TRANSLUCENT);
    }

    static boolean packInUse() {
        return IrisApi.getInstance().isShaderPackInUse();
    }

    static void packAsks() {
        knows = Iris.getCurrentPackName();
        checked = blind = false;
        elsewhere = 0;
    }

    /**
     * Right after the sheet's first draw in a pack: whether the program it ran in reads its data where they lie, a line in
     * the log either way. Without its mark the sheet is some plain block to the pack: no wave, or a strip of other blocks'
     * textures on the sea. Then it is not drawn again, and the pack's still sea stays whole.
     * (Asked once a pack: a driver may have to wait for the answer.) A draw that ran in any other program, the mod's own or
     * one of a shadow pass, says nothing about the pack: it is only noted, and the next one looked at.
     */
    static void check() {
        if (checked) return;
        int program = GL20C.glGetInteger(GL20C.GL_CURRENT_PROGRAM);
        // (the patched water program reads the rivers' surface; the mod's own does not)
        if (ShadowRenderingState.areShadowsCurrentlyBeingRendered() || GL20C.glGetUniformLocation(program, "uRiverBox") < 0) {
            if (++elsewhere == 1) LOG.info("The surf's first draw with {} ran in another program ({}), not in its water program", knows, program);
            checked = elsewhere >= 200;
            return;
        }
        checked = true;
        StringBuilder wrong = new StringBuilder();
        List<VertexFormatElement> elements = format().getElements();
        for (int i = 0; i < elements.size(); i++) {
            String name = elements.get(i).name();
            if (!READS.contains(name)) continue;
            int at = GL20C.glGetAttribLocation(program, name);
            if (at != i) wrong.append(at < 0 ? "; it does not read " + name : "; it reads " + name + " at " + at + ", the mesh has it at " + i);
        }
        if (wrong.isEmpty()) LOG.info("The surf is drawn in the water program of {}", knows);
        else {
            blind = true;
            LOG.warn("No surf with {}: its water program {} does not know the waves' mesh{}", knows, program, wrong);
        }
    }

    static boolean packKnows() {
        return knows != null && packInUse() && knows.equals(Iris.getCurrentPackName());
    }

    /** Whether the pack in use can draw the surf's mesh, as far as is known. */
    static boolean draws() {
        return packKnows() && !blind;
    }
}
