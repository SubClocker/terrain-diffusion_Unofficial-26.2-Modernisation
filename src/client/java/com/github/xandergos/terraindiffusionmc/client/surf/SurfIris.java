package com.github.xandergos.terraindiffusionmc.client.surf;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.api.v0.IrisProgram;
import net.irisshaders.iris.vertices.IrisVertexFormats;

/** The surf under Iris: its mesh runs in a pack's water program. Touched only when Iris is installed. */
final class SurfIris {
    /** The pack whose programs asked for the surf's data. */
    private static String knows;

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
    }

    static boolean packKnows() {
        return knows != null && packInUse() && knows.equals(Iris.getCurrentPackName());
    }
}
